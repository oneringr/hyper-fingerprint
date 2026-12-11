package top.onering.hyperfingerprint.hook

import android.animation.ValueAnimator
import android.content.SharedPreferences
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
import top.onering.hyperfingerprint.config.canDrawArtwork
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.prepareCachedArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.onering.hyperfingerprint.config.usesSameMedia
import kotlin.math.roundToInt

class FingerprintModule : XposedModule() {
    private data class Rendered(val settings: Artwork, val artwork: PreparedArtwork)

    private data class PressLayer(val mode: PressMode, val rendered: Rendered? = null)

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

    private data class PressPresentation(val view: View, val artwork: PreparedArtwork, val playback: ArtworkPlayback)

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
    private var referenceDensity = 0
    private val stockIcons = mutableMapOf<Scene, StockFingerprint?>()
    private val frameMatrix = Matrix()
    private var prefs: SharedPreferences? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var installPressHook: (() -> HookHandle)? = null
    private var pressHook: HookHandle? = null
    private val loader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "HyperFingerprint-artwork").apply { isDaemon = true }
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != "com.android.systemui") return
        try {
            attachRenderer(param.classLoader)
        } catch (failure: ReflectiveOperationException) {
            log(Log.WARN, TAG, "This SystemUI fingerprint renderer is not supported", failure)
            return
        }
        loader.execute(::connectProfiles)
        log(Log.INFO, TAG, "GXZW icon renderer installed (API $apiVersion)")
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
            PreviewOwner.attach(this, classLoader)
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

        fun refreshTouch(icon: Any) {
            touchEffects?.post(icon) { _, view -> view.invalidate() }
        }

        fun visualTouch(icon: Any, down: Boolean, eventDialog: Any?) {
            val effects = touchEffects ?: return
            effects.post(icon) { owner, view ->
                val current = snapshot
                if (!current.config.managesPress) return@post
                val appWindow = !keyguard.getBoolean(owner) && !dozing.getBoolean(owner)
                val dialog = if (appWindow) previewOwner?.currentDialog() else null
                if (dialog !== eventDialog || (appWindow && dialog == null)) return@post
                val caller = dialog?.let { previewOwner?.callingPackage(it) }
                if (down) {
                    if (!view.canDrawArtwork() || effects.isPressed(view, dialog)) return@post
                    effects.startPress(view, dialog)
                    if (caller != null && ValueAnimator.areAnimatorsEnabled()) {
                        val preview = current.preview.takeIf { caller == MODULE_PACKAGE }
                        if (pressLayer(current, Scene.APP, preview, caller).mode == PressMode.SYSTEM) {
                            effects.startNative(owner, view)
                        }
                    }
                } else if (effects.isPressed(view, dialog)) {
                    effects.clearPress(view)
                    endPress(view)
                    effects.restoreIcon(owner, view, view.canDrawArtwork() && caller != null)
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
                        val icon = chain.thisObject
                        val eventDialog = if (!keyguard.getBoolean(icon) && !iconDozing.getBoolean(icon)) {
                            previewOwner?.currentDialog()
                        } else null
                        chain.proceed().also {
                            when (action) {
                                MotionEvent.ACTION_DOWN -> visualTouch(icon, down = true, eventDialog)
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> visualTouch(icon, down = false, eventDialog)
                            }
                        }
                    }
                }
            } catch (failure: ReflectiveOperationException) {
                log(Log.WARN, TAG, "GXZW touch listener is unavailable", failure)
            }
        }

        hook(onTouchDown).setId("hyperfingerprint.touch-down").intercept { chain ->
            val icon = chain.thisObject
            val newPress = !touchDown.getBoolean(icon)
            if (newPress) {
                aodPressUntil = if (iconDozing.getBoolean(icon)) Long.MAX_VALUE else 0L
            }
            chain.proceed().also { if (newPress) refreshTouch(icon) }
        }
        hook(onTouchUp).setId("hyperfingerprint.touch-up").intercept { chain ->
            val icon = chain.thisObject
            val released = touchDown.getBoolean(icon)
            if (released && aodPressUntil == Long.MAX_VALUE) {
                aodPressUntil = SystemClock.uptimeMillis() + AOD_WAKE_HANDOFF_MS
            }
            chain.proceed().also { if (released) refreshTouch(icon) }
        }
        hook(clear).setId("hyperfingerprint.clear").intercept { chain ->
            val view = chain.thisObject as View
            val owner = view.parent
            val pressed = container.isInstance(owner) && if (keyguard.getBoolean(owner) || dozing.getBoolean(owner)) {
                collecting.getBoolean(owner) || touchEffects?.isPressed(view) == true
            } else {
                previewOwner?.currentDialog()?.let { touchEffects?.isPressed(view, it) } == true
            }
            if (!pressed) {
                touchEffects?.clearPress(view)
                endPresentation(view)
                endPress(view)
            }
            chain.proceed()
        }
        hook(onDraw).setId("hyperfingerprint.draw").intercept { chain ->
            val view = chain.thisObject as View
            val owner = view.parent
            if (!container.isInstance(owner) || !view.canDrawArtwork()) {
                endPresentation(view)
                endPress(view)
                touchEffects?.clearPress(view)
                return@intercept chain.proceed()
            }
            if (activeDrawingView?.get() !== view) activeDrawingView = WeakReference(view)
            val current = snapshot
            if (!current.config.managesPress) {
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
            val dialog = if (isDozing || keyguardAuth) null else previewOwner?.currentDialog()
            val callingPackage = dialog?.let { previewOwner?.callingPackage(it) }
            val keepAod = !isDozing && callingPackage == null && retainAodAcrossWake(view)
            if (keepAod && !keepingAodAcrossWake) log(Log.INFO, TAG, "Kept AOD artwork across fingerprint wake")
            keepingAodAcrossWake = keepAod
            val target = when {
                isDozing || keepAod -> Scene.ALWAYS_ON
                keyguardAuth -> Scene.LOCKSCREEN
                else -> Scene.APP
            }
            val pressed = if (target == Scene.APP) {
                dialog != null && touchEffects?.isPressed(view, dialog) == true
            } else {
                collecting.getBoolean(owner) || touchEffects?.isPressed(view) == true
            }
            val previous = present?.takeIf { it.view === view }
            if (stockBitmap == null && !pressed) {
                endPresentation(view)
                endPress(view)
                return@intercept chain.proceed()
            }
            val isEditor = callingPackage == MODULE_PACKAGE
            if (isEditor && editorView?.get() !== view) editorView = WeakReference(view)
            val preview = current.preview?.takeIf { isEditor }
            val rendered = if (preview != null) preview.rendered
                else current.icons[target].takeIf { target != Scene.APP || callingPackage != null }
            val layer = pressLayer(current, target, preview, callingPackage)
            val overlay = layer.rendered.takeIf { pressed }
            val idleAppPrompt = current.config.managesPress && dialog != null && !pressed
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
            if (overlay == null) endPress(view)
            val showSceneStock = preview != null && scene != Scene.APP && rendered == null
            if (rendered == null && overlay == null && !suppressNative && !showSceneStock) return@intercept chain.proceed()
            val nativeBackground = (background.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
            val system = stockIcon(view.resources, scene)
            val reference = system?.edge ?: (if (nativeAnimation) nativeBackground else stockBitmap)
                ?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
                ?: minOf(iconWidth.getInt(null), iconHeight.getInt(null)).toFloat()
            val canvas = chain.args[0] as Canvas
            val metrics = view.resources.displayMetrics
            if (rendered != null) {
                val session = presentation(
                    view, target, rendered, preview?.spec, reference, pressed || (nativeAnimation && !suppressNative),
                )
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                rendered.artwork.draw(canvas, rendered.settings, view.width, view.height, reference, metrics,
                    freeze = session.playback?.frozen == true)
            } else if (suppressNative || showSceneStock) {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val idle = idleIcon.takeIf { idleIconView?.get() === view && idleIconScene == target && it?.isRecycled == false }
                val base = if (showSceneStock) system?.bitmap ?: nativeBackground ?: idle
                    else idle ?: nativeBackground ?: system?.bitmap
                if (base != null) drawNativeForeground(view, canvas, base, 1f)
            } else {
                chain.proceed()
            }
            if (nativeAnimation && !suppressNative && stockBitmap != null && (rendered != null || showSceneStock)) {
                drawNativeForeground(view, canvas, stockBitmap, frameScale.getFloat(view))
            }
            if (overlay != null) {
                val playback = pressPlayback(view, scene, overlay, preview != null)
                overlay.artwork.draw(canvas, overlay.settings, view.width, view.height, reference, metrics,
                    freeze = playback?.frozen == true)
            }
            null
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
        if (referenceDensity != density) {
            referenceDensity = density
            stockIcons.clear()
        }
        val iconScene = if (scene == Scene.ALWAYS_ON) Scene.ALWAYS_ON else Scene.LOCKSCREEN
        if (!stockIcons.containsKey(iconScene)) {
            val stock = try {
                StockFingerprint.decode(resources, iconScene)
            } catch (_: Resources.NotFoundException) {
                null
            }
            stockIcons[iconScene] = stock
        }
        return stockIcons[iconScene]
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

    private fun pressLayer(state: Snapshot, target: Scene, preview: RenderedPreview?, caller: String?): PressLayer {
        if (!state.config.managesPress) return SYSTEM_PRESS
        if (preview?.press != null) return preview.press
        val scene = preview?.spec?.scene ?: target
        if (scene == Scene.APP && caller == null) return SYSTEM_PRESS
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

    private fun drawNativeForeground(view: View, canvas: Canvas, frame: Bitmap, scale: Float) {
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

    private fun connectProfiles() {
        try {
            val preferences = getRemotePreferences(FingerprintConfig.GROUP)
            val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == FingerprintConfig.KEY || key == PromptPreview.KEY || key == null) {
                    loader.execute(::reloadProfiles)
                }
            }
            prefs = preferences
            listener = observer
            preferences.registerOnSharedPreferenceChangeListener(observer)
            reloadProfiles()
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to connect LSPosed preferences", failure)
        }
    }

    private fun reloadProfiles() {
        try {
            val config = FingerprintConfig.decode(prefs?.getString(FingerprintConfig.KEY, null))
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
                val prepared = settings.values.toSet().associateWith { effect ->
                    val existing = previous.press.values.firstOrNull {
                        it.mode == effect.mode && it.rendered?.settings == effect.artwork
                    } ?: previous.press[settings.entries.first { it.value == effect }.key]
                    preparePress(effect, existing)
                }
                settings.mapValues { (_, effect) -> prepared.getValue(effect) }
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
            if (previous.config != config) activeDrawingView?.get()?.postInvalidate()
            if (previous.preview !== preview) editorView?.get()?.postInvalidate()
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to read appearance settings", failure)
        }
    }

    private fun preparePress(effect: PressEffect, previous: PressLayer?): PressLayer = when (effect.mode) {
        PressMode.SYSTEM -> SYSTEM_PRESS
        PressMode.OFF -> NO_PRESS
        PressMode.CUSTOM -> prepare(effect.artwork, previous?.rendered, cacheOnly = true)
            ?.takeIf { (it.artwork.animation != null) == (effect.artwork.type == ArtworkType.MOTION) }
            ?.let { PressLayer(PressMode.CUSTOM, it) } ?: SYSTEM_PRESS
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
