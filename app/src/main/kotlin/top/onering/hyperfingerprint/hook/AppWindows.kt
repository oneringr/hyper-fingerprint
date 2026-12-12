package top.onering.hyperfingerprint.hook

import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field

/** HyperOS can show the sensor without an AuthController dialog. Both views are reused. */
internal class AppWindows private constructor(private val showing: Field) {
    private class Window(val icon: Any, val owner: Any)

    @Volatile private var active: Window? = null

    fun currentFor(view: Any?): Any? = active?.takeIf {
        (view === it.icon || view === it.owner) && showing.getBoolean(view)
    }

    companion object {
        fun attach(
            module: XposedModule,
            manager: Class<*>,
            handles: MutableList<HookHandle>,
            onDismiss: (Any) -> Unit,
        ): AppWindows {
            val icon = manager.getField("mMiuiGxzwIconView")
            val host = icon.type.getDeclaredField("mMiuiGxzwAnimView").apply { isAccessible = true }
            val owner = host.type.getField("mMiuiGxzwAnimView")
            val windows = AppWindows(icon.type.getField("mShowing"))
            val shown = manager.getField("mShowed")
            val keyguard = manager.getField("mKeyguardAuthen")
            val health = manager.getField("mHealthAppAuthen")
            val enrolling = icon.type.getField("mEnrolling")
            val show = manager.getDeclaredMethod("showGxzwView", Boolean::class.javaPrimitiveType)
            val dismiss = manager.getDeclaredMethod("dismissGxzwView")

            // Publish before show posts the first frame to the GXZW drawing thread.
            handles += module.hook(show).setId("hyperfingerprint.window-show").intercept { chain ->
                val instance = chain.thisObject
                val touch = icon.get(instance)
                if (touch == null || keyguard.getBoolean(instance) || health.getBoolean(instance) ||
                    enrolling.getBoolean(touch)
                ) {
                    windows.active = null
                } else if (!shown.getBoolean(instance)) {
                    val drawing = host.get(touch)?.let { owner.get(it) }
                    windows.active = drawing?.let { Window(touch, it) }
                }
                chain.proceed()
            }
            handles += module.hook(dismiss).setId("hyperfingerprint.window-dismiss").intercept { chain ->
                val closing = windows.active
                windows.active = null
                chain.proceed().also { if (closing != null) onDismiss(closing.icon) }
            }
            return windows
        }
    }
}
