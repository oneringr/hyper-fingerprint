package top.onering.hyperfingerprint.config

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.DisplayMetrics
import android.util.TypedValue
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val Artwork.hasContour: Boolean
    get() = (border.enabled && border.color ushr 24 != 0) || (glow.enabled && glow.color ushr 24 != 0)

/** Reuses pixel and distance buffers across all frames of a single render size. */
internal class ArtworkRaster(
    artwork: Artwork,
    source: Bitmap?,
    reference: Float,
    metrics: DisplayMetrics,
    reuseOutput: Boolean = true,
    rasterScale: Float = 1f,
) : AutoCloseable {
    private val density = metrics.density
    private val border = if (artwork.border.enabled && artwork.border.color ushr 24 != 0)
        artwork.border.size * density * rasterScale else 0f
    private val glow = if (artwork.glow.enabled && artwork.glow.color ushr 24 != 0)
        artwork.glow.size * density * rasterScale else 0f
    private val padding = if (artwork.hasContour) ceil(border + glow).toInt() + 2 else 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val imageBounds: Rect
    private val width: Int
    private val height: Int
    val pixelCount: Long get() = width.toLong() * height
    private val sourceBitmap: Bitmap?
    private val sourceCanvas: Canvas?
    private val outputBuffer: Bitmap?
    private val outputCanvas: Canvas?
    private val pixels: IntArray?
    private val distances: ContourDistance?

    init {
        val width: Int
        val height: Int
        if (source != null) {
            val scale = reference * artwork.scale / (100f * maxOf(source.width, source.height))
            width = (source.width * scale).roundToInt().coerceAtLeast(1)
            height = (source.height * scale).roundToInt().coerceAtLeast(1)
        } else {
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, artwork.fontSize.toFloat(), metrics)
            val measured = paint.measureText(artwork.text)
            val limit = reference * Artwork.SCALE_RANGE.last / 100f
            if (measured > limit) paint.textSize *= limit / measured
            val glyphBounds = Rect()
            paint.getTextBounds(artwork.text, 0, artwork.text.length, glyphBounds)
            val halfWidth = maxOf(paint.measureText(artwork.text) / 2f - glyphBounds.left,
                glyphBounds.right - paint.measureText(artwork.text) / 2f)
            val font = paint.fontMetrics
            width = ceil(halfWidth * 2).toInt().coerceAtLeast(1) + 2
            height = ceil(font.descent - font.ascent).toInt().coerceAtLeast(1) + 2
        }
        val contentWidth = (width * rasterScale).roundToInt().coerceAtLeast(1)
        val contentHeight = (height * rasterScale).roundToInt().coerceAtLeast(1)
        if (source == null) paint.textSize *= rasterScale
        this.width = contentWidth + 2 * padding
        this.height = contentHeight + 2 * padding
        imageBounds = Rect(padding, padding, contentWidth + padding, contentHeight + padding)
        sourceBitmap = if (artwork.hasContour) newOutput() else null
        sourceCanvas = sourceBitmap?.let(::Canvas)
        outputBuffer = if (reuseOutput) newOutput() else null
        outputCanvas = outputBuffer?.let(::Canvas)
        pixels = sourceBitmap?.let { IntArray(this.width * this.height) }
        distances = sourceBitmap?.let { ContourDistance(this.width, this.height) }
    }

    private fun newOutput() =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    fun render(frame: Bitmap?, artwork: Artwork): Bitmap {
        val result = outputBuffer ?: newOutput()
        val canvas = outputCanvas ?: Canvas(result)
        val baseAlpha = if (frame == null) artwork.color ushr 24 else 255
        val alpha = (baseAlpha * artwork.opacity.toAlpha() + 127) / 255
        val source = sourceBitmap
        val field = distances
        if (source == null || field == null) {
            result.eraseColor(Color.TRANSPARENT)
            drawContent(canvas, frame, artwork, alpha)
            return result
        }

        source.eraseColor(Color.TRANSPARENT)
        drawContent(checkNotNull(sourceCanvas), frame, artwork, 255)
        val pixels = checkNotNull(pixels)
        if (hasTransparentBackground(source, pixels)) {
            field.measure(pixels)
            for (i in pixels.indices) {
                val coverage = 1f - (pixels[i] ushr 24) / 255f
                if (coverage == 0f) {
                    pixels[i] = 0
                    continue
                }
                val distance = sqrt(field.squared[i]) - 0.5f
                val stroke = ((border + 0.5f - distance).coerceIn(0f, 1f) * coverage *
                    (artwork.border.color ushr 24)).roundToInt()
                val fade = if (glow == 0f) 0f else
                    (1f - (distance - border).coerceAtLeast(0f) / glow).coerceIn(0f, 1f)
                val light = (fade * fade * coverage * (artwork.glow.color ushr 24)).roundToInt()
                pixels[i] = overlay(artwork.border.color, if (border == 0f) 0 else stroke, artwork.glow.color, light)
            }
            result.setPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        } else {
            result.eraseColor(Color.TRANSPARENT)
        }
        paint.alpha = alpha
        canvas.drawBitmap(source, 0f, 0f, paint)
        return result
    }

    private fun drawContent(canvas: Canvas, frame: Bitmap?, artwork: Artwork, alpha: Int) {
        if (frame != null) {
            paint.alpha = alpha
            canvas.drawBitmap(frame, null, imageBounds, paint)
        } else {
            paint.color = artwork.color or 0xFF000000.toInt()
            paint.alpha = alpha
            val font = paint.fontMetrics
            canvas.drawText(artwork.text, width / 2f, (height - font.ascent - font.descent) / 2f, paint)
        }
    }

    private fun hasTransparentBackground(source: Bitmap, pixels: IntArray): Boolean {
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        // Padded transparency alone would put a rectangle around an opaque photograph.
        for (y in imageBounds.top until imageBounds.bottom) {
            for (x in imageBounds.left until imageBounds.right) {
                if (pixels[y * width + x] ushr 24 < ContourDistance.ALPHA_THRESHOLD) return true
            }
        }
        return false
    }

    override fun close() {
        sourceBitmap?.recycle()
        outputBuffer?.recycle()
    }

    private fun overlay(front: Int, frontAlpha: Int, back: Int, backAlpha: Int): Int {
        if (frontAlpha == 0) return (back and 0xFFFFFF) or (backAlpha shl 24)
        val behind = (backAlpha * (255 - frontAlpha) + 127) / 255
        val alpha = frontAlpha + behind
        val red = (((front ushr 16 and 255) * frontAlpha + (back ushr 16 and 255) * behind) / alpha)
        val green = (((front ushr 8 and 255) * frontAlpha + (back ushr 8 and 255) * behind) / alpha)
        val blue = (((front and 255) * frontAlpha + (back and 255) * behind) / alpha)
        return Color.argb(alpha, red, green, blue)
    }
}

/** Squared Euclidean distance transform, one linear pass per axis. */
private class ContourDistance(private val width: Int, private val height: Int) {
    val squared = FloatArray(width * height)
    private val scratch = FloatArray(squared.size)
    private val sites = IntArray(maxOf(width, height))
    private val boundaries = FloatArray(sites.size + 1)

    fun measure(pixels: IntArray) {
        for (i in pixels.indices) squared[i] = if (pixels[i] ushr 24 >= ALPHA_THRESHOLD) 0f else 1e12f
        for (y in 0 until height) transform(squared, scratch, y * width, 1, width)
        for (x in 0 until width) transform(scratch, squared, x, width, height)
    }

    private fun transform(input: FloatArray, output: FloatArray, start: Int, step: Int, length: Int) {
        var end = 0
        sites[0] = 0
        boundaries[0] = Float.NEGATIVE_INFINITY
        boundaries[1] = Float.POSITIVE_INFINITY
        for (i in 1 until length) {
            val value = input[start + i * step]
            var intersection: Float
            while (true) {
                val site = sites[end]
                intersection = ((value - input[start + site * step]) / (i - site) + i + site) / 2
                if (intersection > boundaries[end]) break
                end--
            }
            sites[++end] = i
            boundaries[end] = intersection
            boundaries[end + 1] = Float.POSITIVE_INFINITY
        }
        end = 0
        for (i in 0 until length) {
            while (boundaries[end + 1] < i) end++
            val distance = i - sites[end]
            output[start + i * step] = input[start + sites[end] * step] + distance * distance
        }
    }

    companion object {
        const val ALPHA_THRESHOLD = 16
    }
}
