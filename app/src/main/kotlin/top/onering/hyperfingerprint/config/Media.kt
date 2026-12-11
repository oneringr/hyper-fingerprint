package top.onering.hyperfingerprint.config

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.TypedValue
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_ASSET_BYTES = 16 * 1024 * 1024
internal const val MAX_DECODED_EDGE = 640
private val STILL_MIME_TYPES = listOf("image/png", "image/jpeg", "image/webp")
private val MOTION_MIME_TYPES = listOf("image/gif", "image/webp")
internal val ARTWORK_MIME_TYPES = (STILL_MIME_TYPES + MOTION_MIME_TYPES).distinct().toTypedArray()

fun InputStream.readArtworkBytes(): ByteArray =
    readNBytes(MAX_ASSET_BYTES + 1).also {
        require(it.isNotEmpty() && it.size <= MAX_ASSET_BYTES) { "请选择 16 MB 以内的素材" }
    }

class PreparedArtwork(
    private val drawable: Drawable? = null,
    private val firstFrame: Bitmap? = null,
    private val cacheDensity: Int? = null,
) {
    val isCached get() = cacheDensity != null

    private data class TextLayout(
        val text: String,
        val size: Float,
        val limit: Float,
        val displaySize: Float,
        val baselineOffset: Float,
    )

    val animation = (drawable as? AnimatedImageDrawable)?.let { ArtworkPlayback.Animation(it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val drawBounds = Rect()
    private val bitmapBounds = RectF()
    private var textLayout: TextLayout? = null

    fun draw(
        canvas: Canvas,
        settings: Artwork,
        width: Int,
        height: Int,
        referenceSize: Float,
        metrics: DisplayMetrics,
        freeze: Boolean,
    ) {
        val centerX = width / 2f + settings.offsetX * metrics.density
        val centerY = height / 2f + settings.offsetY * metrics.density
        if (cacheDensity != null) {
            val image = checkNotNull(drawable)
            val factor = metrics.densityDpi.toFloat() / cacheDensity
            drawImage(canvas, image, centerX, centerY, factor, 255, freeze)
            return
        }
        val alpha = settings.opacity.toAlpha()
        if (settings.type == ArtworkType.TEXT) {
            if (settings.text.isBlank()) return
            paint.color = settings.color
            paint.alpha = (paint.alpha * alpha + 127) / 255
            val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, settings.fontSize.toFloat(), metrics)
            val limit = min(referenceSize * Artwork.SCALE_RANGE.last / 100f, width.toFloat())
            val cached = textLayout
            val layout = if (cached != null && cached.text == settings.text && cached.size == size && cached.limit == limit) {
                cached
            } else {
                paint.textSize = size
                val measured = paint.measureText(settings.text)
                if (measured > limit) paint.textSize *= limit / measured
                val fontMetrics = paint.fontMetrics
                TextLayout(
                    settings.text, size, limit, paint.textSize, -(fontMetrics.ascent + fontMetrics.descent) / 2f,
                )
                    .also { textLayout = it }
            }
            paint.textSize = layout.displaySize
            if (alpha != 0) canvas.drawText(settings.text, centerX, centerY + layout.baselineOffset, paint)
            return
        }

        val image = drawable ?: return
        val edge = (referenceSize * settings.scale / 100f)
        val factor = min(
            min(edge, width.toFloat()) / image.intrinsicWidth,
            min(edge, height.toFloat()) / image.intrinsicHeight,
        )
        drawImage(canvas, image, centerX, centerY, factor, alpha, freeze)
    }

    private fun drawImage(canvas: Canvas, image: Drawable, centerX: Float, centerY: Float, factor: Float, alpha: Int, freeze: Boolean) {
        if (alpha == 0) return
        val halfWidth = image.intrinsicWidth * factor / 2
        val halfHeight = image.intrinsicHeight * factor / 2
        bitmapBounds.set(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight)
        if (freeze && firstFrame != null) {
            paint.color = Color.WHITE
            paint.alpha = alpha
            canvas.drawBitmap(firstFrame, null, bitmapBounds, paint)
        } else {
            drawBounds.set(
                (centerX - halfWidth).roundToInt(),
                (centerY - halfHeight).roundToInt(),
                (centerX + halfWidth).roundToInt(),
                (centerY + halfHeight).roundToInt(),
            )
            if (image.alpha != alpha) image.alpha = alpha
            if (image.bounds != drawBounds) image.bounds = drawBounds
            image.draw(canvas)
        }
    }
}

internal fun prepareCachedArtwork(buffer: ByteBuffer, cache: ArtworkCache): PreparedArtwork {
    val source = ImageDecoder.createSource(buffer)
    val drawable = ImageDecoder.decodeDrawable(source)
    val first = if (drawable is AnimatedImageDrawable) ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    } else null
    return PreparedArtwork(drawable, first, cache.density)
}

internal fun decodeArtworkFrame(bytes: ByteArray): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        resize(decoder, info)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

internal fun Artwork.usesSameMedia(other: Artwork): Boolean =
    asset != null && asset == other.asset && type == other.type && type.isMedia

private fun ImageDecoder.ImageInfo.mediaType(): ArtworkType? = when {
    isAnimated && mimeType in MOTION_MIME_TYPES -> ArtworkType.MOTION
    !isAnimated && mimeType in STILL_MIME_TYPES -> ArtworkType.IMAGE
    else -> null
}

internal fun importArtwork(bytes: ByteArray, needsFirstFrame: Boolean): Pair<ArtworkType, PreparedArtwork> =
    decodeMedia(bytes, expectedType = null, needsFirstFrame)

fun prepareArtwork(settings: Artwork, bytes: ByteArray? = null, needsFirstFrame: Boolean = true): PreparedArtwork? {
    if (settings.type == ArtworkType.SYSTEM) return null
    if (settings.type == ArtworkType.TEXT) {
        return if (settings.text.isBlank()) null else PreparedArtwork()
    }
    return decodeMedia(requireNotNull(bytes), settings.type, needsFirstFrame).second
}

private fun decodeMedia(
    bytes: ByteArray, expectedType: ArtworkType?, needsFirstFrame: Boolean,
): Pair<ArtworkType, PreparedArtwork> {
    val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    var type: ArtworkType? = null
    val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
        val detected = requireNotNull(info.mediaType()) { "请选择 PNG、JPG、GIF 或 WebP 素材" }
        require(expectedType == null || detected == expectedType) {
            if (expectedType == ArtworkType.MOTION) "请选择 GIF 或动态 WebP" else "请选择 PNG、JPG 或静态 WebP"
        }
        type = detected
        resize(decoder, info)
    }
    val first = if (needsFirstFrame && type == ArtworkType.MOTION) ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        resize(decoder, info)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    } else null
    return checkNotNull(type) to PreparedArtwork(drawable, first)
}

private fun resize(decoder: ImageDecoder, info: ImageDecoder.ImageInfo) {
    val width = info.size.width
    val height = info.size.height
    val edge = maxOf(width, height)
    if (edge > MAX_DECODED_EDGE) {
        val ratio = MAX_DECODED_EDGE.toFloat() / edge
        decoder.setTargetSize(
            (width * ratio).roundToInt().coerceAtLeast(1),
            (height * ratio).roundToInt().coerceAtLeast(1),
        )
    }
}
