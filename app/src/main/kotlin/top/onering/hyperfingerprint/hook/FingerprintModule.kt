package top.onering.hyperfingerprint.hook

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.TypedValue
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkGuides
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.PromptPreview
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.canDrawArtwork
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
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
        val rendered: Rendered?,
        val preview: PromptPreview?,
        val playback: ArtworkPlayback?,
        val guides: ArtworkGuides?,
        var referenceSize: Float,
        var pressed: Boolean,
    )

    @Volatile private var snapshot = Snapshot()
    private var present: Presentation? = null
    @Volatile private var editorView: WeakReference<View>? = null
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
        val keyguardLayout = classLoader.loadClass(prefix + "GxzwNoRotateFrameLayout")
        val bitmap = drawingView.getField("mBitmap")
        val background = drawingView.getField("mBackgroundBitmap")
        val frameScale = drawingView.getField("mScale")
        val animating = drawingView.getField("mDrawGxzwAnimation")
        val dozing = container.getDeclaredField("mDozing").apply { isAccessible = true }
        val collecting = container.getDeclaredField("mCollecting").apply { isAccessible = true }
        val keyguard = keyguardLayout.getDeclaredField("mKeyguardAuthen").apply { isAccessible = true }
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
            val target = when {
                dozing.getBoolean(owner) -> Target.ALWAYS_ON
                keyguard.getBoolean(owner) -> Target.LOCKSCREEN
                else -> Target.APP_PROMPT
            }
            val current = snapshot
            val isEditor = target == Target.APP_PROMPT && previewOwner?.isEditorPrompt() == true
            if (isEditor && editorView?.get() !== view) editorView = WeakReference(view)
            val preview = current.preview?.takeIf { isEditor }
            val rendered = when (target) {
                Target.LOCKSCREEN -> current.lockscreen?.takeIf { current.config.lockscreenEnabled }
                Target.ALWAYS_ON -> current.alwaysOn?.takeIf { current.config.alwaysOnEnabled }
                Target.APP_PROMPT -> if (preview != null) preview.rendered
                else current.lockscreen?.takeIf { current.config.appPromptEnabled }
            }
            if (rendered == null && preview == null) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val reference = if (nativeAnimation) {
                val nativeBackground = (background.get(view) as? Bitmap)?.takeUnless { it.isRecycled }
                nativeBackground?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
            } else {
                stockBitmap?.let { minOf(it.width, it.height).toFloat() } ?: previous?.referenceSize
            } ?: minOf(iconWidth.getInt(null), iconHeight.getInt(null)).toFloat()
            val canvas = chain.args[0] as Canvas
            val session = presentation(view, target, rendered, preview?.spec, reference, pressed)
            val result = if (rendered == null) {
                chain.proceed()
            } else {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val textSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, rendered.settings.fontSize.toFloat(), view.resources.displayMetrics,
                )
                rendered.artwork.draw(
                    canvas, rendered.settings, view.width, view.height, reference, textSize,
                    freeze = session.playback?.frozen == true,
                )
                if (nativeAnimation && stockBitmap != null) {
                    drawNativeForeground(view, canvas, stockBitmap, frameScale.getFloat(view))
                }
                null
            }
            if (preview != null) {
                session.guides?.draw(
                    canvas, view.width, view.height, reference, preview.spec.originalColor, preview.spec.maximumColor,
                )
            }
            result
        }
    }

    private fun presentation(
        view: View, target: Target, rendered: Rendered?, preview: PromptPreview?, reference: Float, pressed: Boolean,
    ): Presentation {
        val session = present
        val newPresentation = session == null || session.view !== view || session.target != target ||
            session.rendered !== rendered || session.preview?.id != preview?.id || session.playback?.closed == true
        if (!newPresentation) {
            session.referenceSize = reference
            if (session.pressed != pressed) {
                session.pressed = pressed
                if (pressed && rendered != null) {
                    log(Log.INFO, TAG, "Kept ${rendered.settings.type} during $target press")
                }
            }
            return session
        }
        session?.playback?.close()
        val playback = rendered?.artwork?.animation?.let {
            val once = target == Target.ALWAYS_ON || preview?.scene == Scene.ALWAYS_ON
            ArtworkPlayback(view, it, once).apply { start() }
        }
        val guides = preview?.let { ArtworkGuides(view.resources.displayMetrics.density) }
        val surface = if (preview == null) target.name else "PREVIEW"
        log(Log.INFO, TAG, "Rendered ${rendered?.settings?.type ?: ArtworkType.SYSTEM} in $surface")
        return Presentation(view, target, rendered, preview, playback, guides, reference, pressed)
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
            val preview = when {
                requested == null -> null
                requested == previous.preview?.spec -> previous.preview
                else -> RenderedPreview(requested, prepare(requested.artwork, null))
            }
            snapshot = Snapshot(
                config,
                prepare(config.lockscreen, previous.lockscreen),
                prepare(config.alwaysOn, previous.alwaysOn),
                preview,
            )
            if (previous.preview !== preview) editorView?.get()?.postInvalidate()
        } catch (failure: Exception) {
            log(Log.WARN, TAG, "Unable to read appearance settings", failure)
        }
    }

    private fun prepare(artwork: Artwork, previous: Rendered?): Rendered? {
        if (previous != null && previous.settings == artwork) return previous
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
    }
}
