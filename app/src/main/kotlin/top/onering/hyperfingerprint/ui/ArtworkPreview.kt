package top.onering.hyperfingerprint.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.ArtworkRaster
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.NativeFrames
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.StockFingerprint
import top.onering.hyperfingerprint.config.decodeArtworkFrame
import top.onering.hyperfingerprint.config.hasContour
import top.onering.hyperfingerprint.config.prepareArtwork
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

@Composable
internal fun ArtworkPreview(draft: Draft, scene: Scene, store: ProfileStore, connected: Boolean) {
    val artwork = draft.artwork
    val context = LocalContext.current
    val density = LocalDensity.current
    val stock by produceState<StockFingerprint?>(null, context, scene, density.density) {
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                StockFingerprint.decode(context.packageManager.getResourcesForApplication(StockFingerprint.PACKAGE), scene)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } catch (_: Resources.NotFoundException) {
                null
            }
        }
    }
    val source by produceState<ByteArray?>(null, artwork.type, draft.staged, artwork.asset, connected) {
        value = null
        if (artwork.type != ArtworkType.MOTION && artwork.type != ArtworkType.IMAGE) return@produceState
        try {
            value = draft.staged ?: artwork.asset?.let { store.readAsset(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A disconnected service or incomplete edit leaves the preview empty.
        }
    }
    val loaded by produceState<PreparedArtwork?>(null, artwork.type, source) {
        value = null
        val bytes = source ?: return@produceState
        try {
            value = withContext(Dispatchers.IO) { prepareArtwork(artwork, bytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The editor can still replace an unavailable source.
        }
    }
    val metrics = context.resources.displayMetrics
    val edge = stock?.edge ?: StockFingerprint.FALLBACK_DP * metrics.density
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val contour = contourPreview(artwork, source, edge, metrics, scene == Scene.ALWAYS_ON, resumed)
    val guideColor = MiuixTheme.colorScheme.onSurface.toArgb()
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        AndroidView(
            factory = { PreviewView(it) },
            modifier = Modifier.fillMaxWidth().height(240.dp).padding(12.dp),
            onReset = null,
            onRelease = { it.release() },
            update = { it.update(artwork, loaded, contour, stock, scene == Scene.ALWAYS_ON, guideColor) },
        )
    }
}

@Composable
private fun contourPreview(
    artwork: Artwork, source: ByteArray?, reference: Float, metrics: DisplayMetrics, once: Boolean, resumed: Boolean,
): Bitmap? {
    val live by rememberUpdatedState(artwork.copy(offsetX = 0, offsetY = 0, cache = null))
    val enabled = resumed && artwork.hasContour && artwork.type != ArtworkType.SYSTEM
    val frame by produceState<Bitmap?>(null, enabled, artwork.type, source, reference, metrics.densityDpi, once) {
        value = null
        if (!enabled || (artwork.type != ArtworkType.TEXT && source == null)) return@produceState
        try {
            withContext(Dispatchers.Default) {
                PreviewRaster(reference, metrics).use { raster ->
                    if (artwork.type == ArtworkType.MOTION) {
                        NativeFrames(requireNotNull(source)).use { decoder ->
                            var duration = decoder.next()
                            if (ValueAnimator.areAnimatorsEnabled()) {
                                while (isActive && duration >= 0) {
                                    val started = SystemClock.uptimeMillis()
                                    value = raster.render(decoder.bitmap, live)
                                    delay((duration - (SystemClock.uptimeMillis() - started)).coerceAtLeast(1))
                                    duration = decoder.next()
                                    if (duration < 0 && !once) {
                                        decoder.rewind()
                                        duration = decoder.next()
                                    }
                                }
                            }
                            decoder.rewind()
                            check(decoder.next() >= 0)
                            snapshotFlow { live }.conflate().collect { value = raster.render(decoder.bitmap, it) }
                        }
                    } else {
                        val bitmap = source?.let(::decodeArtworkFrame)
                        try {
                            snapshotFlow { live }.conflate().collect { value = raster.render(bitmap, it) }
                        } finally {
                            bitmap?.recycle()
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w("HyperFingerprint", "Unable to preview contour", failure)
            value = null
        }
    }
    return frame.takeIf { enabled }
}

private class PreviewRaster(private val reference: Float, private val metrics: DisplayMetrics) : AutoCloseable {
    private var geometry: Artwork? = null
    private var raster: ArtworkRaster? = null

    fun render(frame: Bitmap?, artwork: Artwork): Bitmap {
        val layout = artwork.copy(
            opacity = 100,
            color = 0,
            border = artwork.border.withOpacity(if (artwork.border.color ushr 24 != 0) 100 else 0),
            glow = artwork.glow.withOpacity(if (artwork.glow.color ushr 24 != 0) 100 else 0),
        )
        if (layout != geometry) {
            val next = ArtworkRaster(artwork, frame, reference, metrics)
            raster?.close()
            raster = next
            geometry = layout
        }
        val rendered = checkNotNull(raster).render(frame, artwork)
        return checkNotNull(rendered.copy(Bitmap.Config.ARGB_8888, false))
    }

    override fun close() { raster?.close() }
}

private class PreviewView(context: Context) : View(context) {
    private var artwork = Artwork()
    private val text = PreparedArtwork()
    private var image: PreparedArtwork? = null
    private var contour: Bitmap? = null
    private var stock: StockFingerprint? = null
    private var once = false
    private var playback: ArtworkPlayback? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val stockPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val contourPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stockDestination = RectF()
    private val guides = ArtworkGuides(resources.displayMetrics.density)
    private var originalColor = 0

    fun update(
        settings: Artwork,
        prepared: PreparedArtwork?,
        outlined: Bitmap?,
        system: StockFingerprint?,
        playOnce: Boolean,
        original: Int,
    ) {
        val raw = prepared.takeIf { outlined == null }
        if (image !== raw || once != playOnce) {
            release()
            image = raw
            once = playOnce
            if (isAttachedToWindow) startPlayback()
        }
        contour = outlined
        artwork = settings
        stock = system
        if (originalColor != original) stockPaint.colorFilter = PorterDuffColorFilter(original, PorterDuff.Mode.SRC_IN)
        originalColor = original
        invalidate()
    }

    private fun startPlayback() {
        playback = image?.animation?.let { ArtworkPlayback(this, it, once).apply { start() } }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startPlayback()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    fun release() {
        playback?.close()
        playback = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val metrics = resources.displayMetrics
        val density = metrics.density
        val x = width / 2f
        val y = height / 2f
        val system = stock
        val reference = system?.edge ?: StockFingerprint.FALLBACK_DP * density
        val content = if (artwork.type == ArtworkType.TEXT) text else image
        val save = canvas.save()
        val outlined = contour
        if (content != null || outlined != null) {
            val scale = if (artwork.type == ArtworkType.TEXT) Artwork.SCALE_RANGE.last else artwork.scale
            val border = if (artwork.border.enabled) artwork.border.size else 0
            val glow = if (artwork.glow.enabled) artwork.glow.size else 0
            val margin = reference * scale / 200f + (border + glow) * density
            val zoom = minOf(1f, x / (margin + abs(artwork.offsetX) * density),
                y / (margin + abs(artwork.offsetY) * density))
            canvas.scale(zoom, zoom, x, y)
            if (outlined != null) {
                val left = x + artwork.offsetX * density - outlined.width / 2f
                val top = y + artwork.offsetY * density - outlined.height / 2f
                stockDestination.set(left, top, left + outlined.width, top + outlined.height)
                canvas.drawBitmap(outlined, null, stockDestination, contourPaint)
            } else {
                content?.draw(canvas, artwork, width, height, reference, metrics, playback?.frozen == true)
            }
        } else if (artwork.type == ArtworkType.SYSTEM) {
            if (system != null) {
                val halfWidth = system.visibleBounds.width() / 2f
                val halfHeight = system.visibleBounds.height() / 2f
                stockDestination.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
                canvas.drawBitmap(system.bitmap, system.visibleBounds, stockDestination, stockPaint)
            } else {
                paint.color = originalColor
                paint.strokeWidth = 2 * density
                paint.strokeCap = Paint.Cap.ROUND
                for (radius in 5..29 step 6) {
                    val r = radius * reference / 64f
                    canvas.drawArc(x - r, y - r, x + r, y + r, 132f, 270f, false, paint)
                }
            }
        }
        guides.draw(canvas, x, y, reference, originalColor)
        canvas.restoreToCount(save)
    }
}
