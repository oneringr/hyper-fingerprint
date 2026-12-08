package top.onering.hyperfingerprint.hook

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.TypedValue
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.Executors
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.canDrawArtwork
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes

class FingerprintModule : XposedModule() {
    private data class Rendered(val settings: Artwork, val artwork: PreparedArtwork)

    private data class Snapshot(
        val config: FingerprintConfig = FingerprintConfig(),
        val lockscreen: Rendered? = null,
        val alwaysOn: Rendered? = null,
    )

    private enum class Target { LOCKSCREEN, ALWAYS_ON, APP_PROMPT }

    private data class Presentation(
        val view: View,
        val target: Target,
        val rendered: Rendered,
        val playback: ArtworkPlayback?,
    )

    @Volatile private var snapshot = Snapshot()
    private var present: Presentation? = null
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
        val animating = drawingView.getField("mDrawGxzwAnimation")
        val dozing = container.getDeclaredField("mDozing").apply { isAccessible = true }
        val collecting = container.getDeclaredField("mCollecting").apply { isAccessible = true }
        val keyguard = keyguardLayout.getDeclaredField("mKeyguardAuthen").apply { isAccessible = true }
        val onDraw = drawingView.getDeclaredMethod("onDraw", Canvas::class.java)
        val clear = drawingView.getDeclaredMethod("clearAnimationSurface")

        hook(clear).setId("hyperfingerprint.clear").intercept { chain ->
            endPresentation(chain.thisObject as View)
            chain.proceed()
        }
        hook(onDraw).setId("hyperfingerprint.draw").intercept { chain ->
            val view = chain.thisObject as View
            val owner = view.parent
            val stockBitmap = bitmap.get(view) as? Bitmap
            if (!container.isInstance(owner) || stockBitmap == null || stockBitmap.isRecycled ||
                animating.getBoolean(view) || collecting.getBoolean(owner) || !view.canDrawArtwork()
            ) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            val target = when {
                dozing.getBoolean(owner) -> Target.ALWAYS_ON
                keyguard.getBoolean(owner) -> Target.LOCKSCREEN
                else -> Target.APP_PROMPT
            }
            val current = snapshot
            val rendered = when (target) {
                Target.LOCKSCREEN -> current.lockscreen?.takeIf { current.config.lockscreenEnabled }
                Target.ALWAYS_ON -> current.alwaysOn?.takeIf { current.config.alwaysOnEnabled }
                Target.APP_PROMPT -> current.lockscreen?.takeIf { current.config.appPromptEnabled }
            }
            if (rendered == null) {
                endPresentation(view)
                return@intercept chain.proceed()
            }
            draw(view, chain.args[0] as Canvas, target, rendered, stockBitmap)
            null
        }
    }

    private fun draw(view: View, canvas: Canvas, target: Target, rendered: Rendered, stock: Bitmap) {
        var session = present
        val newPresentation = session == null || session.view !== view || session.target != target ||
            session.rendered !== rendered || session.playback?.closed == true
        if (newPresentation) {
            session?.playback?.close()
            val playback = rendered.artwork.animation?.let {
                ArtworkPlayback(view, it, once = target == Target.ALWAYS_ON).apply { start() }
            }
            session = Presentation(view, target, rendered, playback)
            present = session
        }
        val textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, rendered.settings.fontSize.toFloat(), view.resources.displayMetrics,
        )
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        rendered.artwork.draw(
            canvas, rendered.settings, view.width, view.height,
            minOf(stock.width, stock.height).toFloat(), textSize,
            freeze = session.playback?.frozen == true,
        )
        if (newPresentation) {
            log(Log.INFO, TAG, "Rendered ${rendered.settings.type} in $target")
        }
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
                if (key == FingerprintConfig.KEY || key == null) loader.execute(::reloadProfiles)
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
            snapshot = Snapshot(
                config,
                prepare(config.lockscreen, previous.lockscreen),
                prepare(config.alwaysOn, previous.alwaysOn),
            )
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
