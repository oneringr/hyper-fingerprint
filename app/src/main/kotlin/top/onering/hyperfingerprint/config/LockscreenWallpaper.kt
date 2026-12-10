package top.onering.hyperfingerprint.config

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import android.view.WindowManager
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal data class LockscreenWallpaper(
    val bitmap: Bitmap,
    val screenWidth: Int,
    val screenHeight: Int,
    val sensorX: Float,
    val sensorY: Float,
)

internal suspend fun readLockscreenWallpaper(context: Context): LockscreenWallpaper? {
    val window = context.getSystemService(WindowManager::class.java) ?: return null
    val screen = window.maximumWindowMetrics.bounds
    val width = minOf(screen.width(), screen.height())
    val height = maxOf(screen.width(), screen.height())
    if (width <= 0 || height <= 0) return null
    val native = context.display?.supportedModes?.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight }
    val service = WallpaperManager.getInstance(context)
    val sharedWallpaper = try {
        service.getWallpaperId(WallpaperManager.FLAG_LOCK) <= 0
    } catch (_: SecurityException) {
        false
    }
    return runInterruptible(Dispatchers.IO) {
        try {
            val snapshot = File.createTempFile("lockscreen-wallpaper-", null, context.cacheDir)
            try {
                if (!copyWallpaper(snapshot, sharedWallpaper)) return@runInterruptible null
                RandomAccessFile(snapshot, "r").use { header ->
                    val position = header.readLine()?.propertyPair()
                    val size = header.readLine()?.propertyPair()
                    val offset = header.filePointer
                    val bitmap = decodeWallpaper(snapshot, offset, width, height) ?: return@runInterruptible null
                    val nativeWidth = native?.physicalWidth ?: width
                    val nativeHeight = native?.physicalHeight ?: height
                    // HyperOS reports the upper-left of the sensor at the panel's native resolution.
                    val center = if (position != null && size != null) {
                        PointF((position.x + size.x / 2f) / nativeWidth, (position.y + size.y / 2f) / nativeHeight)
                    } else null
                    LockscreenWallpaper(
                        bitmap, width, height,
                        (center?.x?.takeIf { it in 0f..1f } ?: 0.5f) * width,
                        (center?.y?.takeIf { it in 0f..1f } ?: 0.78f) * height,
                    )
                }
            } finally {
                snapshot.delete()
            }
        } catch (_: IOException) {
            null
        }
    }
}

private fun copyWallpaper(destination: File, sharedWallpaper: Boolean): Boolean {
    val command = """
        [ "$(/system/bin/id -u)" = 0 ] || exit 1
        user="$(/system/bin/cmd activity get-current-user)" || exit 1
        case "${'$'}user" in ''|*[!0-9]*) exit 1 ;; esac
        dir="/data/system/users/${'$'}user"
        /system/bin/getprop persist.vendor.sys.fp.fod.location.X_Y
        /system/bin/getprop persist.vendor.sys.fp.fod.size.width_height
        if [ -s "${'$'}dir/wallpaper_lock" ]; then
            exec /system/bin/cat "${'$'}dir/wallpaper_lock"
        fi
        ${if (sharedWallpaper) "exec /system/bin/cat \"\$dir/wallpaper\"" else "exit 1"}
    """.trimIndent()
    val process = ProcessBuilder("su", "-c", command)
        .redirectOutput(destination)
        .redirectError(File("/dev/null"))
        .start()
    try {
        return process.waitFor(8, TimeUnit.SECONDS) && process.exitValue() == 0
    } finally {
        process.destroyForcibly()
    }
}

private fun String.propertyPair(): PointF? {
    val (x, y) = split(',', limit = 2).takeIf { it.size == 2 } ?: return null
    return PointF(x.trim().toIntOrNull()?.toFloat() ?: return null, y.trim().toIntOrNull()?.toFloat() ?: return null)
}

private fun decodeWallpaper(file: File, offset: Long, width: Int, height: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    fun decode(): Bitmap? = file.inputStream().use { input ->
        input.channel.position(offset)
        BitmapFactory.decodeStream(input, null, options)
    }
    decode()
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    // The preview only needs enough pixels for the current display.
    val ratio = maxOf(options.outWidth / width, options.outHeight / height)
    options.inSampleSize = Integer.highestOneBit(ratio.coerceAtLeast(1))
    options.inJustDecodeBounds = false
    return decode()
}
