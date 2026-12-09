package top.onering.hyperfingerprint.config

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect

internal data class StockFingerprint(val bitmap: Bitmap, val visibleBounds: Rect) {
    val edge: Float get() = minOf(visibleBounds.width(), visibleBounds.height()).toFloat()

    companion object {
        const val PACKAGE = "com.android.systemui"
        const val FALLBACK_DP = 54f

        @Suppress("DiscouragedApi")
        fun decode(resources: Resources, scene: Scene): StockFingerprint? {
            // HyperOS uses different assets for the lock screen and Always-on Display.
            val name = if (scene == Scene.ALWAYS_ON) "finger_circle_image_aod" else "finger_circle_image_normal"
            val id = resources.getIdentifier(name, "drawable", PACKAGE)
            if (id == 0) return null
            val bitmap = BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return null
            val bounds = bitmap.visibleBounds()
            return StockFingerprint(bitmap, bounds)
        }
    }
}

private fun Bitmap.visibleBounds(): Rect {
    if (!hasAlpha()) return Rect(0, 0, width, height)
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (pixels[y * width + x] ushr 24 == 0) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
    }
    return if (left < right && top < bottom) Rect(left, top, right, bottom) else Rect(0, 0, width, height)
}
