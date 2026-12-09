package top.onering.hyperfingerprint.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import top.onering.hyperfingerprint.config.prepareArtwork
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ArtworkPreview(draft: Draft, scene: Scene, store: ProfileStore, connected: Boolean) {
    val artwork = draft.artwork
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
    val colors = MiuixTheme.colorScheme
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth().height(172.dp)) {
            AndroidView(
                factory = { PreviewView(it) },
                modifier = Modifier.fillMaxSize().padding(start = 12.dp, top = 28.dp, end = 12.dp, bottom = 10.dp),
                onReset = null,
                onRelease = { it.release() },
                update = {
                    it.update(
                        artwork, loaded, scene == Scene.ALWAYS_ON,
                        colors.onSurface.toArgb(), colors.primary.toArgb(),
                    )
                },
            )
            Text(
                "实线 原始大小   虚线 最大尺寸",
                Modifier.align(Alignment.TopCenter).padding(top = 9.dp),
                color = colors.onSurfaceVariantSummary,
                fontSize = 12.sp,
            )
        }
    }
}

private class PreviewView(context: Context) : View(context) {
    private var artwork = Artwork()
    private val text = PreparedArtwork()
    private var image: PreparedArtwork? = null
    private var once = false
    private var playback: ArtworkPlayback? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val guides = ArtworkGuides(resources.displayMetrics.density)
    private var originalColor = 0
    private var maximumColor = 0

    fun update(settings: Artwork, prepared: PreparedArtwork?, playOnce: Boolean, original: Int, maximum: Int) {
        if (image !== prepared || once != playOnce) {
            release()
            image = prepared
            once = playOnce
            if (isAttachedToWindow) startPlayback()
        }
        artwork = settings
        originalColor = original
        maximumColor = maximum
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
        val density = resources.displayMetrics.density
        val x = width / 2f
        val y = height / 2f
        val reference = minOf(width, height) * 100f / Artwork.SCALE_RANGE.last
        val previewScale = reference / (64f * density)
        val content = if (artwork.type == ArtworkType.TEXT) text else image
        if (content != null) {
            val textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, artwork.fontSize.toFloat(), resources.displayMetrics,
            )
            content.draw(canvas, artwork, width, height, reference, textSize * previewScale, playback?.frozen == true)
        } else if (artwork.type == ArtworkType.SYSTEM) {
            paint.color = originalColor
            paint.strokeWidth = 2 * density
            paint.strokeCap = Paint.Cap.ROUND
            for (radius in 5..17 step 4) {
                val r = radius * reference / 64f
                canvas.drawArc(x - r, y - r, x + r, y + r, 132f, 270f, false, paint)
            }
        }
        guides.draw(canvas, width, height, reference, originalColor, maximumColor)
    }
}
