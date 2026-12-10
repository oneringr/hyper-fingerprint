package top.onering.hyperfingerprint.config

import android.graphics.Bitmap
import android.graphics.Color
import java.lang.ref.Reference
import java.nio.ByteBuffer

/** Keeps the encoded buffer and compositing bitmap alive for the native decoder. */
internal class NativeFrames(bytes: ByteArray) : AutoCloseable {
    private val source = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes).rewind() }
    private val handle = open(source, MAX_DECODED_EDGE)
    val bitmap = try {
        Bitmap.createBitmap(width(handle), height(handle), Bitmap.Config.ARGB_8888)
    } catch (failure: Throwable) {
        close(handle)
        throw failure
    }

    fun next(): Int = next(handle, bitmap)

    fun rewind() {
        rewind(handle)
        bitmap.eraseColor(Color.TRANSPARENT)
    }

    override fun close() {
        close(handle)
        Reference.reachabilityFence(source)
        bitmap.recycle()
    }

    private external fun open(buffer: ByteBuffer, maxEdge: Int): Long
    private external fun width(handle: Long): Int
    private external fun height(handle: Long): Int
    private external fun next(handle: Long, bitmap: Bitmap): Int
    private external fun rewind(handle: Long)
    private external fun close(handle: Long)

    private companion object {
        init {
            System.loadLibrary("fingerprint_frames")
        }
    }
}
