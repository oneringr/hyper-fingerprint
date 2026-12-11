package top.onering.hyperfingerprint.config

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.util.DisplayMetrics
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MAX_RENDER_BYTES = 96L * 1024 * 1024
private const val MAX_RENDER_FRAMES = 900
private const val MAX_FRAME_PIXELS = 300_000_000L
internal class ArtworkCacheTooLarge(message: String) : IllegalStateException(message)

internal fun Context.fingerprintReference(scene: Scene, metrics: DisplayMetrics): Float {
    val stock = try {
        StockFingerprint.decode(packageManager.getResourcesForApplication(StockFingerprint.PACKAGE), scene)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: Resources.NotFoundException) {
        null
    }
    return stock?.let {
        it.bitmap.recycle()
        it.edge
    } ?: StockFingerprint.FALLBACK_DP * metrics.density
}

internal suspend fun buildArtworkCache(
    context: Context,
    scene: Scene,
    artwork: Artwork,
    bytes: ByteArray?,
    publishFile: suspend (String, File) -> Unit,
): ArtworkCache {
    val coroutine = currentCoroutineContext()
    val metrics = context.resources.displayMetrics
    val reference = context.fingerprintReference(scene, metrics)
    val name = "render_${UUID.randomUUID()}"
    val file = File.createTempFile("fingerprint-render-", null, context.cacheDir)
    try {
        if (artwork.type == ArtworkType.MOTION) {
            NativeFrames(requireNotNull(bytes)).use { decoder ->
                ArtworkRaster(artwork, decoder.bitmap, reference, metrics).use { raster ->
                    RandomAccessFile(file, "rw").use { output ->
                        val animation = WebpCache(output)
                        var frames = 0
                        var pixels = 0L
                        val framePixels = decoder.bitmap.width.toLong() * decoder.bitmap.height + raster.pixelCount
                        while (true) {
                            coroutine.ensureActive()
                            val duration = decoder.next()
                            if (duration < 0) break
                            if (++frames > MAX_RENDER_FRAMES) {
                                throw ArtworkCacheTooLarge("动图超过 $MAX_RENDER_FRAMES 帧，请裁剪后重试")
                            }
                            pixels += framePixels
                            if (pixels > MAX_FRAME_PIXELS) {
                                throw ArtworkCacheTooLarge("动图处理量过大，请减少帧数或缩小素材和图标")
                            }
                            coroutine.ensureActive()
                            animation.append(raster.render(decoder.bitmap, artwork), duration)
                        }
                        animation.finish()
                    }
                }
            }
        } else {
            val source = bytes?.let(::decodeArtworkFrame)
            try {
                ArtworkRaster(artwork, source, reference, metrics).use { raster ->
                    file.outputStream().use {
                        check(raster.render(source, artwork).compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            } finally {
                source?.recycle()
            }
        }
        coroutine.ensureActive()
        publishFile(name, file)
        Log.i("HyperFingerprint", "Cached ${artwork.type} for $scene (${file.length()} bytes)")
        return ArtworkCache(name, metrics.densityDpi)
    } finally {
        file.delete()
    }
}

/** Stores fully composited frames as lossless WebP while keeping only one encoded frame in memory. */
private class WebpCache(private val output: RandomAccessFile) {
    private class FrameBuffer : ByteArrayOutputStream() {
        fun writeImageChunk(output: RandomAccessFile): Int {
            var offset = 12
            while (offset + 8 <= count) {
                val length = (buf[offset + 4].toInt() and 255) or
                    ((buf[offset + 5].toInt() and 255) shl 8) or
                    ((buf[offset + 6].toInt() and 255) shl 16) or
                    ((buf[offset + 7].toInt() and 255) shl 24)
                check(length in 1..(count - offset - 8))
                val padded = length + (length and 1) + 8
                check(offset + padded <= count)
                if (buf[offset] == 86.toByte() && buf[offset + 1] == 80.toByte() &&
                    buf[offset + 2] == 56.toByte() && buf[offset + 3] == 76.toByte()
                ) {
                    output.write(buf, offset, padded)
                    return padded
                }
                offset += padded
            }
            error("Missing lossless WebP image chunk")
        }
    }

    private val frame = FrameBuffer()
    private var frames = 0

    fun append(bitmap: Bitmap, duration: Int) {
        if (frames++ == 0) {
            output.writeBytes("RIFF")
            output.littleEndian(0, 4)
            output.writeBytes("WEBPVP8X")
            output.littleEndian(10, 4)
            output.littleEndian(0x12, 4) // Alpha and animation.
            output.littleEndian(bitmap.width - 1, 3)
            output.littleEndian(bitmap.height - 1, 3)
            output.writeBytes("ANIM")
            output.littleEndian(6, 4)
            output.littleEndian(0, 4) // Transparent background.
            output.littleEndian(0, 2) // The player chooses loop or play once.
        }
        frame.reset()
        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 30, frame))
        output.writeBytes("ANMF")
        val lengthOffset = output.filePointer
        output.littleEndian(0, 4)
        output.littleEndian(0, 3) // X and Y at the canvas origin.
        output.littleEndian(0, 3)
        output.littleEndian(bitmap.width - 1, 3)
        output.littleEndian(bitmap.height - 1, 3)
        output.littleEndian(duration.coerceAtMost(0xFFFFFF), 3)
        output.write(2) // Replace the previous frame, including transparent pixels.
        val chunkSize = frame.writeImageChunk(output)
        val end = output.filePointer
        if (end > MAX_RENDER_BYTES) {
            throw ArtworkCacheTooLarge("渲染缓存超过 96 MB，请减少动图帧数或图标尺寸")
        }
        output.seek(lengthOffset)
        output.littleEndian(chunkSize + 16, 4)
        output.seek(end)
    }

    fun finish() {
        check(frames > 0)
        output.seek(4)
        output.littleEndian(output.length().toInt() - 8, 4)
    }

    private fun RandomAccessFile.littleEndian(value: Int, bytes: Int) {
        for (index in 0 until bytes) write(value ushr (8 * index) and 255)
    }
}
