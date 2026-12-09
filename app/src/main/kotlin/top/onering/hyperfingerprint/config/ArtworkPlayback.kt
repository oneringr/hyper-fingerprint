package top.onering.hyperfingerprint.config

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.View
import java.lang.ref.WeakReference

/** Connects the decoded animation to its host View without scheduling redraws when hidden. */
class ArtworkPlayback(
    view: View,
    private val animation: Animation,
    private val once: Boolean,
) : Drawable.Callback, View.OnAttachStateChangeListener {
    private val host = WeakReference(view)
    private val handler = view.handler ?: Handler(Looper.myLooper() ?: Looper.getMainLooper())
    private val drawable = animation.drawable
    var frozen = !ValueAnimator.areAnimatorsEnabled()
        private set
    var closed = false
        private set

    fun start() {
        val view = host.get() ?: return
        view.addOnAttachStateChangeListener(this)
        if (frozen) return
        drawable.callback = this
        drawable.repeatCount = if (once) 0 else AnimatedImageDrawable.REPEAT_INFINITE
        if (once) animation.listenForEnd(this)
        drawable.start()
    }

    fun close() {
        if (closed) return
        closed = true
        if (once) animation.stopListening(this)
        if (drawable.callback === this) {
            drawable.callback = null
            drawable.stop()
        }
        handler.removeCallbacksAndMessages(this)
        host.get()?.removeOnAttachStateChangeListener(this)
    }

    private fun freezeAfterEnd() {
        handler.postAtTime({
            if (!closed && !frozen && !drawable.isRunning) {
                frozen = true
                host.get()?.invalidate()
            }
        }, this, SystemClock.uptimeMillis())
    }

    override fun invalidateDrawable(who: Drawable) {
        host.get()?.takeIf(View::canDrawArtwork)?.postInvalidate()
    }

    override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) {
        if (host.get()?.canDrawArtwork() == true) {
            handler.postAtTime(what, this, at)
        }
    }

    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        handler.removeCallbacks(what, this)
    }

    override fun onViewAttachedToWindow(view: View) = Unit

    override fun onViewDetachedFromWindow(view: View) = close()

    class Animation(val drawable: AnimatedImageDrawable) : Animatable2.AnimationCallback() {
        @Volatile private var playback: ArtworkPlayback? = null
        private var registered = false

        fun listenForEnd(current: ArtworkPlayback) {
            playback = current
            if (!registered) {
                drawable.registerAnimationCallback(this)
                registered = true
            }
        }

        fun stopListening(current: ArtworkPlayback) {
            if (playback === current) playback = null
            // Android's queued animation notifications still access the listener list.
        }

        override fun onAnimationEnd(drawable: Drawable) {
            playback?.freezeAfterEnd()
        }
    }
}

fun View.canDrawArtwork(): Boolean =
    isShown && windowVisibility == View.VISIBLE && display?.state != Display.STATE_OFF
