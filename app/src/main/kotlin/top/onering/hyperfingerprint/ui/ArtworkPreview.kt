package top.onering.hyperfingerprint.ui

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkPlayback
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.StockFingerprint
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
    val loaded by produceState<PreparedArtwork?>(null, artwork.type, draft.staged, artwork.asset, connected) {
        value = null
        if (artwork.type != ArtworkType.MOTION && artwork.type != ArtworkType.IMAGE) return@produceState
        try {
            val bytes = draft.staged ?: artwork.asset?.let { store.readAsset(it) }
            if (bytes != null) value = withContext(Dispatchers.IO) { prepareArtwork(artwork, bytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A disconnected service or incomplete edit leaves the preview empty.
        }
    }
    val guideColor = MiuixTheme.colorScheme.onSurface.toArgb()
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        AndroidView(
            factory = { PreviewView(it) },
            modifier = Modifier.fillMaxWidth().height(240.dp).padding(12.dp),
            onReset = null,
            onRelease = { it.release() },
            update = { it.update(artwork, loaded, stock, scene == Scene.ALWAYS_ON, guideColor) },
        )
    }
}

private class PreviewView(context: Context) : View(context) {
    private var artwork = Artwork()
    private val text = PreparedArtwork()
    private var image: PreparedArtwork? = null
    private var stock: StockFingerprint? = null
    private var once = false
    private var playback: ArtworkPlayback? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val stockPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stockDestination = RectF()
    private val guides = ArtworkGuides(resources.displayMetrics.density)
    private var originalColor = 0

    fun update(
        settings: Artwork,
        prepared: PreparedArtwork?,
        system: StockFingerprint?,
        playOnce: Boolean,
        original: Int,
    ) {
        if (image !== prepared || once != playOnce) {
            release()
            image = prepared
            once = playOnce
            if (isAttachedToWindow) startPlayback()
        }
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
        if (content != null) {
            val scale = if (artwork.type == ArtworkType.TEXT) Artwork.SCALE_RANGE.last else artwork.scale
            val border = if (artwork.border.enabled) artwork.border.size else 0
            val glow = if (artwork.glow.enabled) artwork.glow.size else 0
            val margin = reference * scale / 200f + (border + glow) * density
            val zoom = minOf(1f, x / (margin + abs(artwork.offsetX) * density),
                y / (margin + abs(artwork.offsetY) * density))
            canvas.scale(zoom, zoom, x, y)
            content.draw(canvas, artwork, width, height, reference, metrics, playback?.frozen == true)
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
