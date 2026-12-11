package top.onering.hyperfingerprint.hook

import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Field
import java.lang.reflect.Method

/** Reads the calling package from the currently displayed system biometric dialog. */
internal class PreviewOwner private constructor(private val dialog: Field, private val packageName: Method) {
    @Volatile private var controller: Any? = null

    fun currentDialog(): Any? = controller?.let { dialog.get(it) }

    fun callingPackage(currentDialog: Any): String? = packageName.invoke(currentDialog) as? String

    companion object {
        fun attach(module: XposedModule, loader: ClassLoader, handles: MutableList<HookHandle>): PreviewOwner {
            val controller = loader.loadClass("com.android.systemui.biometrics.AuthController")
            val current = controller.getDeclaredField("mCurrentDialog").apply { isAccessible = true }
            val owner = PreviewOwner(current, current.type.getMethod("getOpPackageName"))
            val show = controller.declaredMethods.firstOrNull { it.name == "showAuthenticationDialog" }
                ?: throw NoSuchMethodException("AuthController.showAuthenticationDialog")
            handles += module.hook(show).setId("hyperfingerprint.preview-owner").intercept { chain ->
                owner.controller = chain.thisObject
                chain.proceed()
            }
            return owner
        }
    }
}
