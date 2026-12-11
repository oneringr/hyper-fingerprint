package top.onering.hyperfingerprint.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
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
import top.onering.hyperfingerprint.config.LockscreenWallpaper
import top.onering.hyperfingerprint.config.NativeFrames
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.StockFingerprint
import top.onering.hyperfingerprint.config.decodeArtworkFrame
import top.onering.hyperfingerprint.config.hasContour
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readLockscreenWallpaper
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun ArtworkPreview(
    draft: Draft, scene: Scene, store: ProfileStore, connected: Boolean,
    effect: Draft? = null, effectAboveIcon: Boolean = false, showGuide: Boolean = true,
) {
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
    val source = artworkSource(draft, store, connected)
    val alwaysOn = scene == Scene.ALWAYS_ON
    val loaded = previewArtwork(draft, source, once = alwaysOn)
    val metrics = context.resources.displayMetrics
    val edge = stock?.edge ?: StockFingerprint.FALLBACK_DP * metrics.density
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val effectSource = artworkSource(effect, store, connected)
    val effectImage = previewArtwork(effect, effectSource, once = false)
    val wallpaper by produceState<LockscreenWallpaper?>(null, context, scene, resumed, density.density) {
        if (scene == Scene.LOCKSCREEN && resumed) value = readLockscreenWallpaper(context)
    }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    val contour = contourPreview(artwork, source, edge, metrics, alwaysOn, resumed, previewSize)
    val guideColor = if (alwaysOn) Color.White else MiuixTheme.colorScheme.onSurface
    val cardColors = if (alwaysOn) {
        CardDefaults.defaultColors(color = Color.Black, contentColor = guideColor)
    } else {
        CardDefaults.defaultColors()
    }
    Card(Modifier.fillMaxWidth(), colors = cardColors, insideMargin = PaddingValues(0.dp)) {
        AndroidView(
            factory = { PreviewView(it) },
            modifier = Modifier.fillMaxWidth().height(240.dp).onSizeChanged { previewSize = it },
            onReset = null,
            onRelease = { it.release() },
            update = {
                it.update(artwork, loaded, contour, stock, wallpaper, alwaysOn, guideColor.toArgb(), showGuide)
                it.updateEffect(effect?.artwork, effectImage.takeIf { resumed }, effectAboveIcon)
            },
        )
    }
}

@Composable
private fun artworkSource(draft: Draft?, store: ProfileStore, connected: Boolean): ByteArray? {
    draft?.staged?.let { return it }
    val artwork = draft?.artwork
    val source by produceState<ByteArray?>(null, artwork?.type, artwork?.asset, connected) {
        value = null
        if (artwork?.type != ArtworkType.MOTION && artwork?.type != ArtworkType.IMAGE) return@produceState
        try {
            value = artwork.asset?.let { store.readAsset(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A disconnected service or incomplete edit leaves the preview empty.
        }
    }
    return source
}

@Composable
private fun previewArtwork(draft: Draft?, source: ByteArray?, once: Boolean): PreparedArtwork? {
    val artwork = draft?.artwork
    val needsFirstFrame = once || !ValueAnimator.areAnimatorsEnabled()
    val loaded by produceState<PreparedArtwork?>(null, artwork?.type, source, needsFirstFrame) {
        value = null
        if (artwork == null || source == null) return@produceState
        try {
            value = draft.importedPreview?.take() ?: withContext(Dispatchers.IO) {
                prepareArtwork(artwork, source, needsFirstFrame)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The editor can still replace an unavailable source.
        }
    }
    return loaded
}

private const val CONTOUR_FRAME_INTERVAL_MS = 50L

private data class ContourFrame(val bitmap: Bitmap, val scale: Float)

@Composable
private fun contourPreview(
    artwork: Artwork, source: ByteArray?, reference: Float, metrics: DisplayMetrics,
    once: Boolean, resumed: Boolean, size: IntSize,
): ContourFrame? {
    val live by rememberUpdatedState(artwork.copy(offsetX = 0, offsetY = 0, cache = null))
    val scale = previewZoom(size.width, size.height, artwork, reference, metrics.density)
    val liveScale by rememberUpdatedState(scale)
    val enabled = resumed && scale > 0f && artwork.hasContour && artwork.type != ArtworkType.SYSTEM
    val frame by produceState<ContourFrame?>(null, enabled, artwork.type, source, reference, metrics.densityDpi, once) {
        value = null
        if (!enabled || (artwork.type != ArtworkType.TEXT && source == null)) return@produceState
        try {
            withContext(Dispatchers.Default) {
                PreviewRaster(reference, metrics).use { raster ->
                    if (artwork.type == ArtworkType.MOTION) {
                        NativeFrames(requireNotNull(source)).use { decoder ->
                            var duration = decoder.next()
                            if (ValueAnimator.areAnimatorsEnabled()) {
                                var frameStart = SystemClock.uptimeMillis()
                                var nextRender = frameStart
                                while (isActive && duration >= 0) {
                                    val now = SystemClock.uptimeMillis()
                                    if (now >= nextRender && liveScale > 0f) {
                                        value = raster.render(decoder.bitmap, live, liveScale)
                                        nextRender = now + CONTOUR_FRAME_INTERVAL_MS
                                    }
                                    frameStart += duration
                                    delay((frameStart - SystemClock.uptimeMillis()).coerceAtLeast(1))
                                    duration = decoder.next()
                                    if (duration < 0 && !once) {
                                        decoder.rewind()
                                        duration = decoder.next()
                                    }
                                }
                            }
                            decoder.rewind()
                            check(decoder.next() >= 0)
                            snapshotFlow { live to liveScale }.conflate().collect { (settings, zoom) ->
                                if (zoom > 0f) value = raster.render(decoder.bitmap, settings, zoom)
                            }
                        }
                    } else {
                        val bitmap = source?.let(::decodeArtworkFrame)
                        try {
                            snapshotFlow { live to liveScale }.conflate().collect { (settings, zoom) ->
                                if (zoom > 0f) value = raster.render(bitmap, settings, zoom)
                            }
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

private fun previewZoom(width: Int, height: Int, artwork: Artwork, reference: Float, density: Float): Float {
    val inset = (12 * density).roundToInt()
    val scale = if (artwork.type == ArtworkType.TEXT) Artwork.SCALE_RANGE.last else artwork.scale
    val border = if (artwork.border.enabled) artwork.border.size else 0
    val glow = if (artwork.glow.enabled) artwork.glow.size else 0
    val margin = reference * scale / 200f + (border + glow) * density
    return minOf(1f, (width / 2f - inset) / (margin + abs(artwork.offsetX) * density),
        (height / 2f - inset) / (margin + abs(artwork.offsetY) * density))
}

private class PreviewRaster(private val reference: Float, private val metrics: DisplayMetrics) : AutoCloseable {
    private var geometry: Artwork? = null
    private var scale = 1f
    private var raster: ArtworkRaster? = null

    fun render(frame: Bitmap?, artwork: Artwork, zoom: Float): ContourFrame {
        val layout = artwork.copy(
            opacity = 100,
            color = 0,
            border = artwork.border.withOpacity(if (artwork.border.color ushr 24 != 0) 100 else 0),
            glow = artwork.glow.withOpacity(if (artwork.glow.color ushr 24 != 0) 100 else 0),
        )
        if (layout != geometry || zoom != scale) {
            // The View can still be drawing the previous bitmap when the worker renders the next one.
            val next = ArtworkRaster(artwork, frame, reference, metrics, reuseOutput = false, rasterScale = zoom)
            raster?.close()
            raster = next
            geometry = layout
            scale = zoom
        }
        return ContourFrame(checkNotNull(raster).render(frame, artwork), scale)
    }

    override fun close() { raster?.close() }
}

private class PreviewView(context: Context) : View(context) {
    private var artwork = Artwork()
    private val text = PreparedArtwork()
    private var image: PreparedArtwork? = null
    private var contour: ContourFrame? = null
    private var stock: StockFingerprint? = null
    private var wallpaper: LockscreenWallpaper? = null
    private var once = false
    private var playback: ArtworkPlayback? = null
    private var effectArtwork: Artwork? = null
    private var effectImage: PreparedArtwork? = null
    private var effectPlayback: ArtworkPlayback? = null
    private var effectAboveIcon = false
    private var showGuide = true
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val stockPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val contourPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val wallpaperPaint = Paint()
    private val wallpaperMatrix = Matrix()
    private val stockDestination = RectF()
    private val guides = ArtworkGuides(resources.displayMetrics.density)
    private var originalColor = 0

    fun update(
        settings: Artwork,
        prepared: PreparedArtwork?,
        outlined: ContourFrame?,
        system: StockFingerprint?,
        background: LockscreenWallpaper?,
        playOnce: Boolean,
        original: Int,
        showGuide: Boolean,
    ) {
        val raw = prepared.takeIf { outlined == null }
        if (image !== raw || once != playOnce) {
            playback?.close()
            playback = null
            image = raw
            once = playOnce
            if (isAttachedToWindow) startPlayback()
        }
        contour = outlined
        artwork = settings
        stock = system
        if (wallpaper !== background || originalColor != original) {
            stockPaint.colorFilter = if (background == null) PorterDuffColorFilter(original, PorterDuff.Mode.SRC_IN) else null
        }
        if (wallpaper !== background) {
            wallpaper = background
            wallpaperPaint.shader = background?.let {
                BitmapShader(it.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
                }
            }
            positionWallpaper()
        }
        originalColor = original
        this.showGuide = showGuide
        invalidate()
    }

    fun updateEffect(settings: Artwork?, prepared: PreparedArtwork?, aboveIcon: Boolean) {
        effectArtwork = settings
        effectAboveIcon = aboveIcon
        if (effectImage === prepared) return
        effectPlayback?.close()
        effectImage = prepared
        effectPlayback = if (isAttachedToWindow) startEffectPlayback() else null
        invalidate()
    }

    private fun startPlayback() {
        playback = image?.animation?.let { ArtworkPlayback(this, it, once).apply { start() } }
    }

    private fun startEffectPlayback() =
        effectImage?.animation?.let { ArtworkPlayback(this, it, once = false).apply { start() } }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startPlayback()
        effectPlayback = startEffectPlayback()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    fun release() {
        playback?.close()
        playback = null
        effectPlayback?.close()
        effectPlayback = null
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        positionWallpaper()
    }

    private fun positionWallpaper() {
        val background = wallpaper ?: return
        val bitmap = background.bitmap
        val scale = maxOf(background.screenWidth.toFloat() / bitmap.width, background.screenHeight.toFloat() / bitmap.height)
        // Keep the wallpaper pixel behind the sensor under the editor's original-size guide.
        val left = (width + background.screenWidth - bitmap.width * scale) / 2f - background.sensorX
        val top = (height + background.screenHeight - bitmap.height * scale) / 2f - background.sensorY
        wallpaperMatrix.setScale(scale, scale)
        wallpaperMatrix.postTranslate(left, top)
        wallpaperPaint.shader?.setLocalMatrix(wallpaperMatrix)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val metrics = resources.displayMetrics
        val density = metrics.density
        val inset = (12 * density).roundToInt()
        val x = width / 2f
        val y = height / 2f
        val system = stock
        val reference = system?.edge ?: StockFingerprint.FALLBACK_DP * density
        val content = if (artwork.type == ArtworkType.TEXT) text else image
        val outlined = contour
        val zoom = if (content != null || outlined != null) {
            previewZoom(width, height, artwork, reference, density)
        } else 1f
        if (zoom <= 0f) return
        val save = canvas.save()
        canvas.scale(zoom, zoom, x, y)
        if (wallpaper != null) {
            canvas.drawRect(x - x / zoom, y - y / zoom, x + x / zoom, y + y / zoom, wallpaperPaint)
        }
        if (!effectAboveIcon) drawEffect(canvas, reference, metrics)
        if (content != null || outlined != null) {
            if (outlined != null) {
                val frameWidth = outlined.bitmap.width / outlined.scale
                val frameHeight = outlined.bitmap.height / outlined.scale
                val left = x + artwork.offsetX * density - frameWidth / 2f
                val top = y + artwork.offsetY * density - frameHeight / 2f
                stockDestination.set(left, top, left + frameWidth, top + frameHeight)
                canvas.drawBitmap(outlined.bitmap, null, stockDestination, contourPaint)
            } else {
                val artworkSave = canvas.save()
                canvas.translate(inset.toFloat(), inset.toFloat())
                content?.draw(canvas, artwork, width - 2 * inset, height - 2 * inset, reference, metrics, playback?.frozen == true)
                canvas.restoreToCount(artworkSave)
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
        if (effectAboveIcon) drawEffect(canvas, reference, metrics)
        if (showGuide) guides.draw(canvas, x, y, reference, originalColor)
        canvas.restoreToCount(save)
    }

    private fun drawEffect(canvas: Canvas, reference: Float, metrics: DisplayMetrics) {
        val settings = effectArtwork ?: return
        effectImage?.draw(canvas, settings, width, height, reference, metrics, effectPlayback?.frozen == true)
    }
}
