package top.onering.hyperfingerprint.hook

import android.os.Handler
import android.util.Log
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.ref.WeakReference

/** Uses the SystemUI view thread and its existing animation cache for app prompts. */
internal class TouchEffects(
    private val host: Field,
    private val handler: Field,
    private val container: Field,
    private val view: Field,
    private val manager: Field,
    private val arguments: Method,
    private val enabled: Method,
    private val start: Method,
    private val drawIcon: Method,
) {
    private var nativeView: WeakReference<View>? = null
    private var pressedView: WeakReference<View>? = null
    private var pressedDialog: WeakReference<Any>? = null

    fun isPressed(view: View, dialog: Any? = null): Boolean {
        val sameDialog = if (dialog == null) pressedDialog == null else pressedDialog?.get() === dialog
        return pressedView?.get() === view && sameDialog
    }

    fun startPress(view: View, dialog: Any?) {
        pressedView = WeakReference(view)
        pressedDialog = dialog?.let { WeakReference(it) }
    }

    fun clearPress(view: View) {
        if (pressedView?.get() === view) {
            pressedView = null
            pressedDialog = null
        }
    }

    fun post(icon: Any?, action: (Any, View) -> Unit) {
        val hostView = host.get(icon) ?: return
        val animationHandler = handler.get(hostView) as? Handler ?: return
        animationHandler.post {
            val owner = container.get(hostView) ?: return@post
            val drawingView = view.get(owner) as? View ?: return@post
            action(owner, drawingView)
        }
    }

    fun startNative(owner: Any, drawingView: View) {
        val animationManager = manager.get(owner) ?: return
        try {
            if (enabled.invoke(animationManager) == true) {
                val args = arguments.invoke(animationManager, false) ?: return
                start.invoke(owner, args)
                nativeView = WeakReference(drawingView)
            }
        } catch (failure: ReflectiveOperationException) {
            Log.w("HyperFingerprint", "Unable to start system effect in app prompt", failure)
        }
    }

    fun restoreIcon(owner: Any, drawingView: View, visiblePrompt: Boolean) {
        if (nativeView?.get() !== drawingView) return
        nativeView = null
        if (visiblePrompt) {
            try {
                drawIcon.invoke(owner, false)
            } catch (failure: ReflectiveOperationException) {
                Log.w("HyperFingerprint", "Unable to redraw icon in app prompt", failure)
            }
        }
    }
}
