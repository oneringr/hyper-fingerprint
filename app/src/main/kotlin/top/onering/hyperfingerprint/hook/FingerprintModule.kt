package top.onering.hyperfingerprint.hook

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.ref.WeakReference
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.MAX_RENDER_BYTES
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.PressEffect
import top.onering.hyperfingerprint.config.PressMode
import top.onering.hyperfingerprint.config.PromptPreview
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.StockFingerprint
import top.onering.hyperfingerprint.config.SystemUiSafety
import top.onering.hyperfingerprint.config.canDrawArtwork
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.prepareCachedArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.onering.hyperfingerprint.config.usesSameMedia
import kotlin.math.roundToInt

class FingerprintModule : XposedModule() {
    private data class Rendered(val settings: Artwork, val artwork: PreparedArtwork)

    private data class PressLayer(val mode: PressMode, val rendered: Rendered? = null, val aboveIcon: Boolean = false)

    private data class RenderedPreview(val spec: PromptPreview, val rendered: Rendered?, val press: PressLayer?)

    private data class Snapshot(
        val config: FingerprintConfig = FingerprintConfig(),
        val icons: Map<Scene, Rendered> = emptyMap(),
        val press: Map<Scene, PressLayer> = emptyMap(),
        val preview: RenderedPreview? = null,
    )

    private data class Presentation(
        val view: View,
        val target: Scene,
        val artwork: PreparedArtwork,
        val preview: PromptPreview?,
        val playback: ArtworkPlayback?,
        var referenceSize: Float,
        var pressed: Boolean,
    )

    private data class StockIcons(
        val density: Int, val normal: StockFingerprint?, val alwaysOn: StockFingerprint?,
    )

    private class StockRequest(val density: Int)

    private data class PressPresentation(val view: View, val artwork: PreparedArtwork, val playback: ArtworkPlayback)

    private class KeyguardFrame(view: View, val scene: Scene, var pressed: Boolean) {
        val host = WeakReference(view)
        var exiting = false
    }

    @Volatile private var snapshot = Snapshot()
    private var present: Presentation? = null
    private var pressPresentation: PressPresentation? = null
    private var idleIconView: WeakReference<View>? = null
    private var idleIconScene: Scene? = null
    private var idleIcon: Bitmap? = null
    @Volatile private var editorView: WeakReference<View>? = null
    @Volatile private var activeDrawingView: WeakReference<View>? = null
    @Volatile private var aodPressUntil = 0L
    private var scheduledAodEnd = 0L
    private var keepingAodAcrossWake = false
    @Volatile private var stockIcons: StockIcons? = null
    private val stockLock = Any()
    private var stockRequest: StockRequest? = null
    private val frameMatrix = Matrix()
    private var prefs: SharedPreferences? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val rendererHooks = mutableListOf<HookHandle>()
    @Volatile private var rendererActive = false
    private var releaseArtwork: ((View) -> Unit)? = null
    private var installPressHook: (() -> HookHandle)? = null
    private var pressHook: HookHandle? = null
    private var checkedCrashHistory = false
    private var safeModeActive = false
    private val loader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "HyperFingerprint-artwork").apply { isDaemon = true }
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != StockFingerprint.PACKAGE) return
        val classLoader = param.classLoader
        val context = try {
            val thread = Class.forName("android.app.ActivityThread")
            val current = thread.getMethod("currentActivityThread").invoke(null)
            current?.let { thread.getMethod("getSystemContext").invoke(it) as? Context }
        } catch (failure: ReflectiveOperationException) {
            log(Log.WARN, TAG, "Unable to access SystemUI exit history", failure)
            null
        }
        loader.execute { connectProfiles(classLoader, context) }
    }

    override fun onHotReloading(param: HotReloadingParam) = false

    private fun attachRenderer(classLoader: ClassLoader) {
        val prefix = "com.miui.keyguard.biometrics.fod."
        val drawingView = classLoader.loadClass(prefix + "MiuiGxzwAnimationView")
        val container = classLoader.loadClass(prefix + "MiuiGxzwAnimView\$MiuiGxzwAnimViewInternal")
        val iconView = classLoader.loadClass(prefix + "MiuiGxzwIconView")
        val keyguardLayout = classLoader.loadClass(prefix + "GxzwNoRotateFrameLayout")
        val bitmap = drawingView.getField("mBitmap")
        val background = drawingView.getField("mBackgroundBitmap")
        val frameScale = drawingView.getField("mScale")
        val animating = drawingView.getField("mDrawGxzwAnimation")
        val dozing = container.getDeclaredField("mDozing").apply { isAccessible = true }
        val collecting = container.getDeclaredField("mCollecting").apply { isAccessible = true }
        val keyguard = keyguardLayout.getDeclaredField("mKeyguardAuthen").apply { isAccessible = true }
        val removing = try {
            container.getDeclaredField("mShouldRemoveView").apply { isAccessible = true }
        } catch (_: NoSuchFieldException) {
            null
        }
        // Only accessed on the GXZW view thread. Also covers stock icons and static effects.
        var keyguardFrame: KeyguardFrame? = null
        val iconDozing = iconView.getDeclaredField("mDozing").apply { isAccessible = true }
        val touchDown = iconView.getDeclaredField("mTouchDown").apply { isAccessible = true }
        val onTouchDown = iconView.getDeclaredMethod("onTouchDown")
        val onTouchUp = iconView.getDeclaredMethod("onTouchUp", Boolean::class.javaPrimitiveType)
        val onDraw = drawingView.getDeclaredMethod("onDraw", Canvas::class.java)
        val clear = drawingView.getDeclaredMethod("clearAnimationSurface")
        val utils = classLoader.loadClass(prefix + "MiuiGxzwUtils")
        val iconWidth = utils.getField("GXZW_ICON_WIDTH")
        val iconHeight = utils.getField("GXZW_ICON_HEIGHT")
        val previewOwner = try {
            PreviewOwner.attach(this, classLoader, rendererHooks)
        } catch (failure: ReflectiveOperationException) {
            log(Log.WARN, TAG, "SystemUI preview entry is unavailable", failure)
            null
        }
        val touchEffects = try {
            val animView = classLoader.loadClass(prefix + "MiuiGxzwAnimView")
            val manager = classLoader.loadClass(prefix + "MiuiGxzwAnimManager")
            TouchEffects(
                iconView.getDeclaredField("mMiuiGxzwAnimView").apply { isAccessible = true },
                animView.getField("mMainHandler"),
                animView.getField("mMiuiGxzwAnimView"),
                container.getField("mMiuiGxzwAnimationView"),
                container.getField("mMiuiGxzwAnimManager"),
                manager.getMethod("getRecognizingAnimArgs", Boolean::class.javaPrimitiveType),
                manager.getMethod("isGxzwAnimTypeValidAndFodAnimEnabled"),
                container.getMethod("startAnim", classLoader.loadClass(prefix + "MiuiGxzwAnimManager\$MiuiGxzwAnimArgs")),
                container.getMethod("drawFingerprintIcon", Boolean::class.javaPrimitiveType),
            )
        } catch (failure: ReflectiveOperationException) {
            log(Log.WARN, TAG, "App prompt animation entry is unavailable", failure)
            null
        }
        val appWindows = try {
            AppWindows.attach(this, classLoader.loadClass(prefix + "MiuiGxzwManager"), rendererHooks) { icon ->
                // A window may close without delivering ACTION_UP to the touch view.
                touchEffects?.post(icon) { owner, view ->
                    if (!rendererActive) return@post
                    touchEffects.clearPress(view)
                    touchEffects.restoreIcon(owner, view, visiblePrompt = false)
                    endPress(view)
                    if (present?.target == Scene.APP) endPresentation(view)
                }
            }
        } catch (failure: ReflectiveOperationException) {
            log(Log.WARN, TAG, "Dialog-free fingerprint windows are unavailable", failure)
            null
        }

        fun appSession(view: Any?, dialog: Any? = previewOwner?.currentDialog()): Any? =
            dialog ?: appWindows?.currentFor(view)

        fun clearArtwork(view: View) {
            if (keyguardFrame?.host?.get() === view) keyguardFrame = null
            touchEffects?.clearPress(view)
            endPresentation(view)
            endPress(view)
        }

        fun refreshTouch(icon: Any) {
            touchEffects?.post(icon) { _, view -> if (rendererActive) view.invalidate() }
        }

        fun visualTouch(icon: Any, down: Boolean, eventSession: Any?) {
            val effects = touchEffects ?: return
            effects.post(icon) { owner, view ->
                val current = snapshot
                if (!rendererActive || !current.config.managesPress) return@post
                val appWindow = !keyguard.getBoolean(owner) && !dozing.getBoolean(owner)
                val dialog = if (appWindow) previewOwner?.currentDialog() else null
                val session = if (appWindow) appSession(owner, dialog) ?: return@post else null
                if (session !== eventSession) return@post
                if (down) {
                    if (!view.canDrawArtwork() || effects.isPressed(view, session)) return@post
                    effects.startPress(view, session)
                    if (appWindow && ValueAnimator.areAnimatorsEnabled()) {
                        val preview = current.preview?.takeIf {
                            dialog != null && previewOwner?.callingPackage(dialog) == MODULE_PACKAGE
                        }
                        if (pressLayer(current, Scene.APP, preview).mode == PressMode.SYSTEM) {
                            effects.startNative(owner, view)
                        }
                    }
                } else if (effects.isPressed(view, session)) {
                    effects.clearPress(view)
                    endPress(view)
                    effects.restoreIcon(owner, view, appWindow && view.canDrawArtwork())
                }
                view.invalidate()
            }
        }

        if (touchEffects != null) {
            try {
                val onTouch = iconView.getDeclaredMethod("onTouch", View::class.java, MotionEvent::class.java)
                installPressHook = {
                    hook(onTouch).setId("hyperfingerprint.visual-touch").intercept { chain ->
                        val action = (chain.args[1] as MotionEvent).actionMasked
                        if (!rendererActive || (action != MotionEvent.ACTION_DOWN &&
                            action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL)
                        ) return@intercept chain.proceed()
                        val icon = chain.thisObject
                        val eventSession = if (!keyguard.getBoolean(icon) && !iconDozing.getBoolean(icon)) {
                            appSession(icon) ?: return@intercept chain.proceed()
                        } else null
                        chain.proceed().also { visualTouch(icon, action == MotionEvent.ACTION_DOWN, eventSession) }
                    }
                }
            } catch (failure: ReflectiveOperationException) {
                log(Log.WARN, TAG, "GXZW touch listener is unavailable", failure)
            }
        }

        rendererHooks += hook(onTouchDown).setId("hyperfingerprint.touch-down").intercept { chain ->
            if (!rendererActive) return@intercept chain.proceed()
            val icon = chain.thisObject
            val newPress = !touchDown.getBoolean(icon)
            if (newPress) {
                aodPressUntil = if (iconDozing.getBoolean(icon)) Long.MAX_VALUE else 0L
            }
            chain.proceed().also { if (newPress) refreshTouch(icon) }
        }
        rendererHooks += hook(onTouchUp).setId("hyperfingerprint.touch-up").intercept { chain ->
            if (!rendererActive) return@intercept chain.proceed()
            val icon = chain.thisObject
            val released = touchDown.getBoolean(icon)
            if (released && aodPressUntil == Long.MAX_VALUE) {
                aodPressUntil = SystemClock.uptimeMillis() + AOD_WAKE_HANDOFF_MS
            }
            chain.proceed().also { if (released) refreshTouch(icon) }
        }
        rendererHooks += hook(clear).setId("hyperfingerprint.clear").intercept { chain ->
            if (!rendererActive) return@intercept chain.proceed()
            val view = chain.thisObject as View
            val owner = view.parent
            val pressed = when {
                !container.isInstance(owner) || removing?.getBoolean(owner) == true -> false
                keyguard.getBoolean(owner) || dozing.getBoolean(owner) ->
                    collecting.getBoolean(owner) || touchEffects?.isPressed(view) == true
                else -> appSession(owner)?.let { touchEffects?.isPressed(view, it) } == true
            }
            if (!pressed) clearArtwork(view)
            chain.proceed()
        }
        rendererHooks += hook(onDraw).setId("hyperfingerprint.draw").intercept { chain ->
            if (!rendererActive) return@intercept chain.proceed()
            val view = chain.thisObject as View
            val owner = view.parent
            if (!container.isInstance(owner) || !view.canDrawArtwork()) {
                clearArtwork(view)
                return@intercept chain.proceed()
            }
            if (activeDrawingView?.get() !== view) activeDrawingView = WeakReference(view)
            val current = snapshot
            if (!current.config.managesPress) {
                keyguardFrame = null
                touchEffects?.clearPress(view)
                touchEffects?.restoreIcon(owner, view, visiblePrompt = true)
                endPress(view)
            }
            if (!current.config.enabled) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val stockBitmap = (bitmap.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
            val nativeAnimation = animating.getBoolean(view)
            val isDozing = dozing.getBoolean(owner)
            val keyguardAuth = keyguard.getBoolean(owner)
            val appWindow = !isDozing && !keyguardAuth
            val dialog = if (appWindow) previewOwner?.currentDialog() else null
            val sessionId = if (appWindow) appSession(owner, dialog) else null
            val keepAod = !isDozing && sessionId == null && retainAodAcrossWake(view)
            if (keepAod && !keepingAodAcrossWake) log(Log.INFO, TAG, "Kept AOD artwork across fingerprint wake")
            keepingAodAcrossWake = keepAod
            // HyperOS clears keyguard and sends a synthetic touch-up while its cached frames
            // are still drawing. Keep the last visible lockscreen layers until the surface clears.
            val last = keyguardFrame?.takeIf { it.host.get() === view }
            val closing = last?.takeIf {
                sessionId == null && nativeAnimation && stockBitmap != null && removing?.getBoolean(owner) == true
            }
            val target = when {
                closing != null -> closing.scene
                isDozing || keepAod -> Scene.ALWAYS_ON
                keyguardAuth -> Scene.LOCKSCREEN
                else -> Scene.APP
            }
            if (target == Scene.APP && sessionId == null) {
                clearArtwork(view)
                return@intercept chain.proceed()
            }
            val pressed = when {
                closing != null -> closing.pressed
                target == Scene.APP -> touchEffects?.isPressed(view, sessionId) == true
                else -> collecting.getBoolean(owner) || touchEffects?.isPressed(view) == true
            }
            val previous = present?.takeIf { it.view === view }
            if (stockBitmap == null && !pressed) {
                keyguardFrame = null
                endPresentation(view)
                endPress(view)
                return@intercept chain.proceed()
            }
            val isEditor = dialog != null && previewOwner?.callingPackage(dialog) == MODULE_PACKAGE
            if (isEditor && editorView?.get() !== view) editorView = WeakReference(view)
            val preview = current.preview?.takeIf { isEditor }
            val rendered = if (preview != null) preview.rendered else current.icons[target]
            val layer = pressLayer(current, target, preview)
            when {
                target == Scene.APP || layer.mode == PressMode.SYSTEM -> keyguardFrame = null
                closing != null -> if (!closing.exiting) {
                    closing.exiting = true
                    log(Log.INFO, TAG, "Kept $target effect during unlock: ${layer.mode}, pressed=$pressed")
                }
                last == null || last.scene != target || last.exiting ->
                    keyguardFrame = KeyguardFrame(view, target, pressed)
                else -> last.pressed = pressed
            }
            val effect = layer.rendered.takeIf { pressed }
            val idleAppPrompt = current.config.managesPress && target == Scene.APP && !pressed
            if (idleAppPrompt) touchEffects?.restoreIcon(owner, view, visiblePrompt = true)
            val suppressNative = nativeAnimation && (layer.mode != PressMode.SYSTEM || idleAppPrompt)
            val scene = preview?.spec?.scene ?: target
            if (!nativeAnimation && stockBitmap != null) {
                if (idleIconView?.get() !== view) idleIconView = WeakReference(view)
                idleIconScene = target
                idleIcon = stockBitmap
            }
            if (rendered == null) {
                endPresentation(view)
            }
            if (effect == null) endPress(view)
            val showSceneStock = preview != null && scene != Scene.APP && rendered == null
            val systemFrame = stockBitmap.takeIf { nativeAnimation && !suppressNative }
            val effectAboveIcon = layer.aboveIcon || !current.config.managesPress
            val reorderSystem = systemFrame != null && !effectAboveIcon
            if (rendered == null && effect == null && !suppressNative && !showSceneStock && !reorderSystem) {
                return@intercept chain.proceed()
            }
            val nativeBackground = (background.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
            val system = stockIcon(view.resources, scene)
            val reference = system?.edge ?: (if (nativeAnimation) nativeBackground else stockBitmap)
                ?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
                ?: minOf(iconWidth.getInt(null), iconHeight.getInt(null)).toFloat()
            val canvas = chain.args[0] as Canvas
            val metrics = view.resources.displayMetrics
            fun drawEffect() {
                if (effect != null) {
                    val playback = pressPlayback(view, scene, effect, preview != null)
                    effect.artwork.draw(canvas, effect.settings, view.width, view.height, reference, metrics,
                        freeze = playback?.frozen == true)
                } else if (systemFrame != null) {
                    drawNativeBitmap(view, canvas, systemFrame, frameScale.getFloat(view))
                }
            }

            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (!effectAboveIcon) drawEffect()
            if (rendered != null) {
                val session = presentation(
                    view, target, rendered, preview?.spec, reference, pressed || (nativeAnimation && !suppressNative),
                )
                rendered.artwork.draw(canvas, rendered.settings, view.width, view.height, reference, metrics,
                    freeze = session.playback?.frozen == true)
            } else if (suppressNative || showSceneStock) {
                val idle = idleIcon.takeIf { idleIconView?.get() === view && idleIconScene == target && it?.isRecycled == false }
                val base = if (showSceneStock) system?.bitmap ?: nativeBackground ?: idle
                    else idle ?: nativeBackground ?: system?.bitmap
                if (base != null) drawNativeBitmap(view, canvas, base, 1f)
            } else if (stockBitmap != null) {
                // The original onDraw clears the canvas. Draw its icon layers here.
                val scale = frameScale.getFloat(view)
                if (nativeBackground != null) drawNativeBitmap(view, canvas, nativeBackground, scale)
                if (systemFrame == null) drawNativeBitmap(view, canvas, stockBitmap, scale)
            }
            if (effectAboveIcon) drawEffect()
            null
        }
        releaseArtwork = { view ->
            clearArtwork(view)
            val owner = view.parent
            if (container.isInstance(owner)) touchEffects?.restoreIcon(owner, view, view.canDrawArtwork())
            view.invalidate()
        }
    }

    private fun removeRenderer() {
        rendererActive = false
        pressHook?.unhook()
        pressHook = null
        installPressHook = null
        rendererHooks.asReversed().forEach(HookHandle::unhook)
        rendererHooks.clear()
        aodPressUntil = 0L
        val release = releaseArtwork
        releaseArtwork = null
        val view = activeDrawingView?.get()
        if (release != null && view != null) {
            view.handler?.post { if (!rendererActive) release(view) }
        }
    }

    private fun retainAodAcrossWake(view: View): Boolean {
        val until = aodPressUntil
        if (until == 0L) return false
        if (until == Long.MAX_VALUE) return true
        val remaining = until - SystemClock.uptimeMillis()
        if (remaining <= 0) return false
        if (scheduledAodEnd != until) {
            scheduledAodEnd = until
            view.postInvalidateDelayed(remaining)
        }
        return true
    }

    private fun stockIcon(resources: Resources, scene: Scene): StockFingerprint? {
        val density = resources.displayMetrics.densityDpi
        val cached = stockIcons
        if (cached?.density == density) return if (scene == Scene.ALWAYS_ON) cached.alwaysOn else cached.normal
        requestStockIcons(resources)
        return null
    }

    private fun requestStockIcons(resources: Resources) {
        val density = resources.displayMetrics.densityDpi
        val request = synchronized(stockLock) {
            if (stockIcons?.density == density || stockRequest?.density == density) return
            StockRequest(density).also { stockRequest = it }
        }
        loader.execute {
            var loaded: StockIcons? = null
            try {
                if (rendererActive && snapshot.config.enabled && resources.displayMetrics.densityDpi == density) {
                    loaded = StockIcons(density, decodeStock(resources, Scene.LOCKSCREEN),
                        decodeStock(resources, Scene.ALWAYS_ON))
                }
            } finally {
                val ready = synchronized(stockLock) {
                    if (stockRequest !== request) false else {
                        stockRequest = null
                        if (loaded != null && resources.displayMetrics.densityDpi == density) {
                            stockIcons = loaded
                            true
                        } else false
                    }
                }
                if (ready) activeDrawingView?.get()?.postInvalidate()
            }
        }
    }

    private fun decodeStock(resources: Resources, scene: Scene): StockFingerprint? = try {
        StockFingerprint.decode(resources, scene)
    } catch (failure: RuntimeException) {
        log(Log.WARN, TAG, "Unable to decode the $scene system fingerprint icon", failure)
        null
    }

    private fun presentation(
        view: View, target: Scene, rendered: Rendered, preview: PromptPreview?, reference: Float, pressed: Boolean,
    ): Presentation {
        val session = present
        val newPresentation = session == null || session.view !== view || session.target != target ||
            session.artwork !== rendered.artwork || session.preview?.id != preview?.id || session.playback?.closed == true
        if (!newPresentation) {
            session.referenceSize = reference
            if (session.pressed != pressed) {
                session.pressed = pressed
                if (pressed) {
                    log(Log.INFO, TAG, "Kept ${rendered.settings.type} during $target press")
                }
            }
            return session
        }
        session?.playback?.close()
        val playback = rendered.artwork.animation?.let {
            val once = target == Scene.ALWAYS_ON || preview?.scene == Scene.ALWAYS_ON
            ArtworkPlayback(view, it, once).apply { start() }
        }
        val surface = if (preview == null) target.name else "PREVIEW"
        val source = if (rendered.artwork.isCached) " from cache" else ""
        log(Log.INFO, TAG, "Rendered ${rendered.settings.type} in $surface$source")
        return Presentation(view, target, rendered.artwork, preview, playback, reference, pressed)
            .also { present = it }
    }

    private fun pressLayer(state: Snapshot, target: Scene, preview: RenderedPreview?): PressLayer {
        if (!state.config.managesPress) return SYSTEM_PRESS
        if (preview?.press != null) return preview.press
        val scene = preview?.spec?.scene ?: target
        return state.press[scene] ?: SYSTEM_PRESS
    }

    private fun pressPlayback(view: View, scene: Scene, rendered: Rendered, preview: Boolean): ArtworkPlayback? {
        val current = pressPresentation
        if (current?.view === view && current.artwork === rendered.artwork && !current.playback.closed) {
            return current.playback
        }
        current?.playback?.close()
        pressPresentation = null
        val animation = rendered.artwork.animation ?: return null
        val playback = ArtworkPlayback(view, animation, once = false).apply { start() }
        pressPresentation = PressPresentation(view, rendered.artwork, playback)
        val label = if (preview) "preview" else scene.name
        log(Log.INFO, TAG, "Playing custom press effect in $label from cache")
        return playback
    }

    private fun endPress(view: View) {
        val current = pressPresentation ?: return
        if (current.view !== view) return
        current.playback.close()
        pressPresentation = null
    }

    private fun drawNativeBitmap(view: View, canvas: Canvas, frame: Bitmap, scale: Float) {
        frameMatrix.setScale(scale, scale)
        frameMatrix.postTranslate(
            ((view.width - frame.width * scale) / 2).roundToInt().toFloat(),
            ((view.height - frame.height * scale) / 2).roundToInt().toFloat(),
        )
        canvas.drawBitmap(frame, frameMatrix, null)
    }

    private fun endPresentation(view: View) {
        val current = present ?: return
        if (current.view !== view) return
        current.playback?.close()
        present = null
    }

    private fun connectProfiles(classLoader: ClassLoader, context: Context?) {
        if (prefs != null) return
        try {
            val preferences = getRemotePreferences(FingerprintConfig.GROUP)
            val safety = context?.let(::SystemUiSafety)
            val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == FingerprintConfig.KEY || key == PromptPreview.KEY || key == null) {
                    loader.execute { reloadProfiles(classLoader, safety, context) }
                }
            }
            prefs = preferences
            listener = observer
            preferences.registerOnSharedPreferenceChangeListener(observer)
            reloadProfiles(classLoader, safety, context)
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to connect LSPosed preferences", failure)
        }
    }

    private fun reloadProfiles(classLoader: ClassLoader, safety: SystemUiSafety?, context: Context?) {
        try {
            val config = FingerprintConfig.decode(prefs?.getString(FingerprintConfig.KEY, null))
            val automatic = if (config.safeMode || safety == null) false else try {
                when {
                    safety.tripTime(config) != 0L -> true
                    checkedCrashHistory -> false
                    else -> {
                        checkedCrashHistory = true
                        safety.checkCrashHistory(config)
                    }
                }
            } catch (failure: Exception) {
                log(Log.WARN, TAG, "Unable to check SystemUI exit history", failure)
                false
            }
            if (config.safeMode || automatic) {
                if (!safeModeActive) {
                    removeRenderer()
                    log(Log.INFO, TAG, "Safe mode active. All fingerprint hooks disabled.")
                }
                safeModeActive = true
                snapshot = Snapshot(config)
                return
            }
            safeModeActive = false
            if (!rendererActive) {
                try {
                    attachRenderer(classLoader)
                    rendererActive = true
                    log(Log.INFO, TAG, "GXZW icon renderer installed (API $apiVersion)")
                } catch (failure: Exception) {
                    removeRenderer()
                    log(Log.WARN, TAG, "This SystemUI fingerprint renderer is not supported", failure)
                    return
                }
            }
            val previous = snapshot
            val requested = if (config.enabled) PromptPreview.decode(prefs?.getString(PromptPreview.KEY, null)) else null
            val icons = if (config.enabled) {
                val settings = Scene.entries.associateWith(config::activeArtwork)
                val prepared = settings.values.toSet().associateWith { artwork ->
                    val existing = previous.icons.values.firstOrNull { it.settings == artwork }
                        ?: previous.icons[settings.entries.first { it.value == artwork }.key]
                    prepare(artwork, existing)
                }
                buildMap {
                    settings.forEach { (scene, artwork) -> prepared[artwork]?.let { put(scene, it) } }
                }
            } else emptyMap()
            val press = if (config.managesPress) {
                val settings = Scene.entries.associateWith(config::activePress)
                val mediaSettings = settings.entries.associateBy { (_, effect) -> effect.mode to effect.artwork }
                val prepared = mediaSettings.mapValues { (_, entry) ->
                    val (scene, effect) = entry
                    val existing = previous.press.values.firstOrNull {
                        it.mode == effect.mode && it.rendered?.settings == effect.artwork
                    } ?: previous.press[scene]
                    preparePress(effect, existing)
                }
                settings.mapValues { (_, effect) -> prepared.getValue(effect.mode to effect.artwork).withOrder(effect.aboveIcon) }
            } else emptyMap()
            if (config.managesPress) {
                if (pressHook == null) pressHook = installPressHook?.invoke()
            } else {
                pressHook?.unhook()
                pressHook = null
            }
            val preview = when {
                requested == null -> null
                requested == previous.preview?.spec -> previous.preview
                else -> {
                    RenderedPreview(
                        requested,
                        prepare(requested.artwork, icons[requested.scene]),
                        requested.pressEffect?.let { preparePress(it, press[requested.scene]) },
                    )
                }
            }
            snapshot = Snapshot(config, icons, press, preview)
            if (config.enabled && stockIcons == null && context != null) {
                val resources = try {
                    context.packageManager.getResourcesForApplication(StockFingerprint.PACKAGE)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                resources?.let(::requestStockIcons)
            }
            if (previous.config != config) activeDrawingView?.get()?.postInvalidate()
            if (previous.preview !== preview) editorView?.get()?.postInvalidate()
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to read appearance settings", failure)
        }
    }

    private fun PressLayer.withOrder(above: Boolean) = if (aboveIcon == above) this else copy(aboveIcon = above)

    private fun preparePress(effect: PressEffect, previous: PressLayer?): PressLayer {
        val layer = when (effect.mode) {
            PressMode.SYSTEM -> SYSTEM_PRESS
            PressMode.OFF -> NO_PRESS
            PressMode.CUSTOM -> prepare(effect.artwork, previous?.rendered, cacheOnly = true)
                ?.takeIf { (it.artwork.animation != null) == (effect.artwork.type == ArtworkType.MOTION) }
                ?.let { PressLayer(PressMode.CUSTOM, it) } ?: SYSTEM_PRESS
        }
        return layer.withOrder(effect.aboveIcon)
    }

    private fun prepare(artwork: Artwork, previous: Rendered?, cacheOnly: Boolean = false): Rendered? {
        val cache = artwork.cache
        if (previous != null) {
            if (previous.settings == artwork) return previous
            val reused = if (cache != null) cache == previous.settings.cache && previous.artwork.isCached
                else !previous.artwork.isCached && artwork.usesSameMedia(previous.settings)
            if (reused) return Rendered(artwork, previous.artwork)
        }
        if (cache != null) {
            try {
                val buffer = ParcelFileDescriptor.AutoCloseInputStream(openRemoteFile(cache.name)).use { input ->
                    val size = input.channel.size()
                    require(size in 1..MAX_RENDER_BYTES)
                    input.channel.map(FileChannel.MapMode.READ_ONLY, 0, size)
                }
                return Rendered(artwork, prepareCachedArtwork(buffer, cache))
            } catch (failure: Exception) {
                log(Log.WARN, TAG, "Unable to load cached artwork", failure)
            }
        }
        if (cacheOnly) return null
        try {
            val bytes = artwork.asset?.let { asset ->
                ParcelFileDescriptor.AutoCloseInputStream(openRemoteFile(asset)).use { it.readArtworkBytes() }
            }
            return prepareArtwork(artwork, bytes)?.let { Rendered(artwork, it) }
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Artwork unavailable. Drawing the system icon.", failure)
            return null
        }
    }

    private companion object {
        const val TAG = "HyperFingerprint"
        const val MODULE_PACKAGE = "top.onering.hyperfingerprint"
        val SYSTEM_PRESS = PressLayer(PressMode.SYSTEM)
        val NO_PRESS = PressLayer(PressMode.OFF)
        // The last GXZW frames can outlive onTouchUp as SystemUI switches off dozing.
        const val AOD_WAKE_HANDOFF_MS = 600L
    }
}
