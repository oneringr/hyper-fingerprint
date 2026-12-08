package top.onering.hyperfingerprint.config

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import java.lang.ref.WeakReference

/** Connects the decoded animation to its host View without scheduling redraws when hidden. */
class ArtworkPlayback(
    view: View,
    private val animation: AnimatedImageDrawable,
    private val once: Boolean,
) : Drawable.Callback, Animatable2.AnimationCallback(), View.OnAttachStateChangeListener {
    private val host = WeakReference(view)
    private val handler = view.handler ?: Handler(Looper.myLooper() ?: Looper.getMainLooper())
    var frozen = !ValueAnimator.areAnimatorsEnabled()
        private set
    var closed = false
        private set

    fun start() {
        val view = host.get() ?: return
        view.addOnAttachStateChangeListener(this)
        if (frozen) return
        animation.callback = this
        animation.repeatCount = if (once) 0 else AnimatedImageDrawable.REPEAT_INFINITE
        animation.registerAnimationCallback(this)
        animation.start()
    }

    fun close() {
        if (closed) return
        closed = true
        animation.unregisterAnimationCallback(this)
        animation.callback = null
        animation.stop()
        handler.removeCallbacksAndMessages(this)
        host.get()?.removeOnAttachStateChangeListener(this)
    }

    override fun onAnimationEnd(drawable: Drawable) {
        if (once) {
            handler.postAtTime({
                if (!closed) {
                    frozen = true
                    host.get()?.invalidate()
                }
            }, this, android.os.SystemClock.uptimeMillis())
        }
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
}

fun View.canDrawArtwork(): Boolean =
    isShown && windowVisibility == View.VISIBLE && display?.state != Display.STATE_OFF
