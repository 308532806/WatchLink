# Modern Xposed API annotations are compile-time only.
-dontwarn io.github.libxposed.annotation.**

# These strings identify classes in OHealth's defining classloader, not our
# bundled Kotlin/Compose copies. R8 otherwise rewrites Class.forName strings to
# our private obfuscated names, breaking only the minified native UI adapter.
-keepnames class kotlin.Pair
-keepnames interface kotlin.jvm.functions.Function1 {
    public java.lang.Object invoke(java.lang.Object);
}
-keepnames interface kotlin.jvm.functions.Function2 {
    public java.lang.Object invoke(java.lang.Object, java.lang.Object);
}
-keepnames interface androidx.compose.runtime.Composer
-keepnames class kotlin.Unit {
    public static final kotlin.Unit INSTANCE;
}

# LSPosed loads this class from META-INF/xposed/java_init.list, outside the
# application's call graph. Keep its name and framework callbacks unchanged;
# do not rely on R8 rewriting the Java entry resource.
-keep public class io.github.watchlink.xposed.WatchLinkModule {
    public <init>();
    public void onModuleLoaded(...);
    public void onPackageReady(...);
    public boolean onHotReloading(...);
    public void onHotReloaded(...);
}

# Resolve lifecycle owner type in the host loader, not the module AndroidX copy.
-keepnames class androidx.fragment.app.FragmentActivity
