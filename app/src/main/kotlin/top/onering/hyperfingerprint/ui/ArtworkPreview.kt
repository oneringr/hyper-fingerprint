package top.onering.hyperfingerprint.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import top.yukonga.miuix.kmp.basic.Text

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
    Box(
        Modifier.fillMaxWidth().height(172.dp).clip(RoundedCornerShape(24.dp))
            .background(
                if (scene == Scene.LOCKSCREEN) {
                    Brush.linearGradient(listOf(Color(0xFF203B5C), Color(0xFF111D35), Color(0xFF101828)))
                } else {
                    Brush.linearGradient(listOf(Color(0xFF171A21), Color(0xFF080A10)))
                }
            ),
    ) {
        AndroidView(
            factory = { PreviewView(it) },
            modifier = Modifier.fillMaxSize(),
            onReset = null,
            onRelease = { it.release() },
            update = { it.update(artwork, loaded, scene == Scene.ALWAYS_ON) },
        )
        Text(
            "预览",
            Modifier.align(Alignment.TopStart).padding(16.dp),
            color = Color(0xFFDAE8F6),
            fontSize = 12.sp,
        )
    }
}

private class PreviewView(context: Context) : View(context) {
    private var artwork = Artwork()
    private val text = PreparedArtwork()
    private var image: PreparedArtwork? = null
    private var once = false
    private var playback: ArtworkPlayback? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun update(settings: Artwork, prepared: PreparedArtwork?, playOnce: Boolean) {
        if (image !== prepared || once != playOnce) {
            release()
            image = prepared
            once = playOnce
            if (isAttachedToWindow) startPlayback()
        }
        artwork = settings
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
        paint.strokeWidth = density
        paint.color = 0x376FBAFE
        canvas.drawCircle(x, y, 42 * density, paint)
        paint.color = 0x1FA8D8FF
        canvas.drawCircle(x, y, 55 * density, paint)
        val content = if (artwork.type == ArtworkType.TEXT) text else image
        if (content != null) {
            val textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, artwork.fontSize.toFloat(), resources.displayMetrics,
            )
            content.draw(canvas, artwork, width, height, 70 * density, textSize, playback?.frozen == true)
        } else if (artwork.type == ArtworkType.SYSTEM) {
            paint.color = 0xFFE1EFFB.toInt()
            paint.strokeWidth = 2 * density
            paint.strokeCap = Paint.Cap.ROUND
            for (radius in 5..17 step 4) {
                val r = radius * density
                canvas.drawArc(x - r, y - r, x + r, y + r, 132f, 270f, false, paint)
            }
        }
    }
}
