package top.onering.hyperfingerprint.hook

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
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.ref.WeakReference
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.MAX_RENDER_BYTES
import top.onering.hyperfingerprint.config.PreparedArtwork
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

    private data class RenderedPreview(val spec: PromptPreview, val rendered: Rendered?)

    private data class Snapshot(
        val config: FingerprintConfig = FingerprintConfig(),
        val lockscreen: Rendered? = null,
        val alwaysOn: Rendered? = null,
        val preview: RenderedPreview? = null,
    )

    private enum class Target { LOCKSCREEN, ALWAYS_ON, APP_PROMPT }

    private data class Presentation(
        val view: View,
        val target: Target,
        val artwork: PreparedArtwork,
        val preview: PromptPreview?,
        val playback: ArtworkPlayback?,
        var referenceSize: Float,
        var pressed: Boolean,
    )

    @Volatile private var snapshot = Snapshot()
    private var present: Presentation? = null
    @Volatile private var editorView: WeakReference<View>? = null
    @Volatile private var aodPressUntil = 0L
    private var scheduledAodEnd = 0L
    private var keepingAodAcrossWake = false
    private var referenceDensity = 0
    private val referenceSizes = FloatArray(Scene.entries.size) { Float.NaN }
    private val frameMatrix = Matrix()
    private var prefs: SharedPreferences? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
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

        hook(onTouchDown).setId("hyperfingerprint.touch-down").intercept { chain ->
            val owner = chain.thisObject
            if (!touchDown.getBoolean(owner)) {
                aodPressUntil = if (iconDozing.getBoolean(owner)) Long.MAX_VALUE else 0L
            }
            chain.proceed()
        }
        hook(onTouchUp).setId("hyperfingerprint.touch-up").intercept { chain ->
            if (touchDown.getBoolean(chain.thisObject) && aodPressUntil == Long.MAX_VALUE) {
                aodPressUntil = SystemClock.uptimeMillis() + AOD_WAKE_HANDOFF_MS
            }
            chain.proceed()
        }
        hook(clear).setId("hyperfingerprint.clear").intercept { chain ->
            val view = chain.thisObject as View
            if (!container.isInstance(view.parent) || !collecting.getBoolean(view.parent)) endPresentation(view)
            chain.proceed()
        }
        hook(onDraw).setId("hyperfingerprint.draw").intercept { chain ->
            val view = chain.thisObject as View
            val owner = view.parent
            if (!container.isInstance(owner) || !view.canDrawArtwork()) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val stockBitmap = (bitmap.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
            val nativeAnimation = animating.getBoolean(view)
            val pressed = collecting.getBoolean(owner) || nativeAnimation
            val previous = present?.takeIf { it.view === view }
            if (stockBitmap == null && (!pressed || previous == null)) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val isDozing = dozing.getBoolean(owner)
            val keyguardAuth = keyguard.getBoolean(owner)
            val callingPackage = if (isDozing || keyguardAuth) null else previewOwner?.callingPackage()
            val keepAod = !isDozing && callingPackage == null && retainAodAcrossWake(view)
            if (keepAod && !keepingAodAcrossWake) log(Log.INFO, TAG, "Kept AOD artwork across fingerprint wake")
            keepingAodAcrossWake = keepAod
            val target = when {
                isDozing || keepAod -> Target.ALWAYS_ON
                keyguardAuth -> Target.LOCKSCREEN
                else -> Target.APP_PROMPT
            }
            val current = snapshot
            val isEditor = callingPackage == "top.onering.hyperfingerprint"
            if (isEditor && editorView?.get() !== view) editorView = WeakReference(view)
            val preview = current.preview?.takeIf { isEditor }
            val rendered = when (target) {
                Target.LOCKSCREEN -> current.lockscreen?.takeIf { current.config.lockscreenEnabled }
                Target.ALWAYS_ON -> current.alwaysOn?.takeIf { current.config.alwaysOnEnabled }
                Target.APP_PROMPT -> if (preview != null) preview.rendered
                else current.lockscreen?.takeIf { current.config.appPromptEnabled }
            }
            if (rendered == null) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val scene = preview?.spec?.scene ?: if (target == Target.ALWAYS_ON) Scene.ALWAYS_ON else Scene.LOCKSCREEN
            val reference = stockReference(view.resources, scene) ?: if (nativeAnimation) {
                val nativeBackground = (background.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
                nativeBackground?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
            } else {
                stockBitmap?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
            } ?: minOf(iconWidth.getInt(null), iconHeight.getInt(null)).toFloat()
            val canvas = chain.args[0] as Canvas
            val session = presentation(view, target, rendered, preview?.spec, reference, pressed)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            rendered.artwork.draw(
                canvas, rendered.settings, view.width, view.height, reference, view.resources.displayMetrics,
                freeze = session.playback?.frozen == true,
            )
            if (nativeAnimation && stockBitmap != null) {
                drawNativeForeground(view, canvas, stockBitmap, frameScale.getFloat(view))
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

    private fun stockReference(resources: Resources, scene: Scene): Float? {
        val density = resources.displayMetrics.densityDpi
        if (referenceDensity != density) {
            referenceDensity = density
            referenceSizes.fill(Float.NaN)
        }
        val index = scene.ordinal
        if (referenceSizes[index].isNaN()) {
            val stock = try {
                StockFingerprint.decode(resources, scene)
            } catch (_: Resources.NotFoundException) {
                null
            }
            referenceSizes[index] = stock?.edge ?: 0f
            stock?.bitmap?.recycle()
            if (stock != null) log(Log.INFO, TAG, "Stock $scene artwork: ${stock.edge.toInt()} px at $density dpi")
        }
        return referenceSizes[index].takeIf { it > 0f }
    }

    private fun presentation(
        view: View, target: Target, rendered: Rendered, preview: PromptPreview?, reference: Float, pressed: Boolean,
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
            val once = target == Target.ALWAYS_ON || preview?.scene == Scene.ALWAYS_ON
            ArtworkPlayback(view, it, once).apply { start() }
        }
        val surface = if (preview == null) target.name else "PREVIEW"
        val source = if (rendered.artwork.isCached) " from cache" else ""
        log(Log.INFO, TAG, "Rendered ${rendered.settings.type} in $surface$source")
        return Presentation(view, target, rendered.artwork, preview, playback, reference, pressed)
            .also { present = it }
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
            val requested = PromptPreview.decode(prefs?.getString(PromptPreview.KEY, null))
            val lockscreen = if (config.lockscreenEnabled || config.appPromptEnabled) {
                prepare(config.lockscreen, previous.lockscreen)
            } else null
            val alwaysOn = if (config.alwaysOnEnabled) prepare(config.alwaysOn, previous.alwaysOn) else null
            val preview = when {
                requested == null -> null
                requested == previous.preview?.spec -> previous.preview
                else -> {
                    val saved = if (requested.scene == Scene.ALWAYS_ON) alwaysOn else lockscreen
                    RenderedPreview(requested, prepare(requested.artwork, saved))
                }
            }
            snapshot = Snapshot(config, lockscreen, alwaysOn, preview)
            if (previous.preview !== preview) editorView?.get()?.postInvalidate()
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to read appearance settings", failure)
        }
    }

    private fun prepare(artwork: Artwork, previous: Rendered?): Rendered? {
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
        // The last GXZW frames can outlive onTouchUp as SystemUI switches off dozing.
        const val AOD_WAKE_HANDOFF_MS = 600L
    }
}
