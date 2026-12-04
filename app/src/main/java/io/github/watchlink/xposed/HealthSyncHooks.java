package io.github.watchlink.xposed;

import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;

/** API 101 installs the same hooks; API 102 additionally assigns stable hook IDs. */
final class HealthSyncHooks {
    static XposedInterface.HookBuilder hook(XposedInterface module, Method method, String id) {
        XposedInterface.HookBuilder builder = module.hook(method);
        if (module.getApiVersion() >= XposedInterface.API_102) builder.setId(id);
        return builder;
    }

    private HealthSyncHooks() {}
}
