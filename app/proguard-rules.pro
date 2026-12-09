# LSPosed reads this class name from META-INF/xposed/java_init.list.
-keep,allowoptimization public class top.onering.hyperfingerprint.hook.FingerprintModule {
    public <init>();
    public void onPackageReady(io.github.libxposed.api.XposedModuleInterface$PackageReadyParam);
    public boolean onHotReloading(io.github.libxposed.api.XposedModuleInterface$HotReloadingParam);
}
