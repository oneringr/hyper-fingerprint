package top.onering.hyperfingerprint.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import top.onering.hyperfingerprint.config.Artwork

internal class ArtworkGuides(density: Float) {
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val dashed = DashPathEffect(floatArrayOf(5 * density, 3 * density), 0f)

    fun draw(canvas: Canvas, width: Int, height: Int, original: Float, inner: Int, outer: Int) {
        val centerX = width / 2f
        val centerY = height / 2f
        val maximum = original * Artwork.SCALE_RANGE.last / 100f
        border.color = inner
        border.pathEffect = null
        drawBox(canvas, centerX, centerY, original)
        border.color = outer
        border.pathEffect = dashed
        drawBox(canvas, centerX, centerY, maximum)
    }

    private fun drawBox(canvas: Canvas, x: Float, y: Float, size: Float) {
        val horizontal = (minOf(x * 2, size) - border.strokeWidth).coerceAtLeast(0f) / 2
        val vertical = (minOf(y * 2, size) - border.strokeWidth).coerceAtLeast(0f) / 2
        canvas.drawRect(x - horizontal, y - vertical, x + horizontal, y + vertical, border)
    }
}
