package top.onering.hyperfingerprint.ui

import android.graphics.Canvas
import android.graphics.Paint

internal class ArtworkGuides(density: Float) {
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    fun draw(canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        border.color = color
        val half = (size - border.strokeWidth).coerceAtLeast(0f) / 2
        canvas.drawRect(x - half, y - half, x + half, y + half, border)
    }
}
