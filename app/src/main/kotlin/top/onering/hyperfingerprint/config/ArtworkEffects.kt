package top.onering.hyperfingerprint.config

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader

internal class ArtworkEffects {
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint by lazy(LazyThreadSafetyMode.NONE) { Paint().apply { shader = RuntimeShader(GLOW_SHADER) } }
    private val lastBounds = RectF()
    private var lastCorner = -1f
    private var lastRadius = -1f
    private var lastColor = 0

    fun draw(canvas: Canvas, bounds: RectF, settings: Artwork, density: Float) {
        val stroke = if (settings.border.enabled) settings.border.size * density else 0f
        val halfStroke = stroke / 2f
        val left = bounds.left - halfStroke
        val top = bounds.top - halfStroke
        val right = bounds.right + halfStroke
        val bottom = bounds.bottom + halfStroke
        val corner = minOf(8 * density, bounds.width() / 2, bounds.height() / 2) + halfStroke
        if (settings.glow.enabled && settings.glow.color ushr 24 != 0) {
            val radius = settings.glow.size * density
            val color = settings.glow.color
            val shader = glowPaint.shader as RuntimeShader
            if (lastBounds.left != left || lastBounds.top != top || lastBounds.right != right ||
                lastBounds.bottom != bottom || lastCorner != corner
            ) {
                shader.setFloatUniform("center", (left + right) / 2, (top + bottom) / 2)
                shader.setFloatUniform("halfSize", (right - left) / 2, (bottom - top) / 2)
                shader.setFloatUniform("corner", corner)
                lastBounds.set(left, top, right, bottom)
                lastCorner = corner
            }
            if (lastRadius != radius) {
                shader.setFloatUniform("radius", radius)
                lastRadius = radius
            }
            if (lastColor != color) {
                shader.setColorUniform("tint", color)
                lastColor = color
            }
            canvas.drawRect(left - radius, top - radius, right + radius, bottom + radius, glowPaint)
        }
        if (stroke > 0 && settings.border.color ushr 24 != 0) {
            borderPaint.color = settings.border.color
            borderPaint.strokeWidth = stroke
            canvas.drawRoundRect(left, top, right, bottom, corner, corner, borderPaint)
        }
    }

    private companion object {
        const val GLOW_SHADER = """
            uniform float2 center;
            uniform float2 halfSize;
            uniform float corner;
            uniform float radius;
            layout(color) uniform half4 tint;

            half4 main(float2 point) {
                float2 q = abs(point - center) - halfSize + corner;
                float distance = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
                half alpha = tint.a * (1.0 - smoothstep(0.0, radius, abs(distance)));
                return half4(tint.rgb * alpha, alpha);
            }
        """
    }
}
