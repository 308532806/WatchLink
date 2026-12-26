package io.github.watchlink.xposed;

import android.content.SharedPreferences;
import dalvik.system.BaseDexClassLoader;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exempts Huawei Health's watch transport (:PhoneService) and daemon (:DaemonService)
 * processes from ColorOS Athena swipe-up o-kill(40) inside system_server while allowing
 * the main UI process and webview sandbox to be reclaimed normally.
 */
final class SystemAthenaSwipeKeepAliveBridge {
    private static final String ATHENA_KILL_UTILS_CLASS = "com.oplus.athena.systemservice.utils.p";
    private static final String ATHENA_KILL_METHOD = "e";
    private static final String KILL_HOOK_ID = "system.athena.swipe.keepalive";
    private static final String LOADER_HOOK_ID_PREFIX = "system.athena.loader.";
    private static final int KILL_REASON_SWIPE_UP = 40;
    private static final String EXTRA_SWIPE_UP = "swipe up";
    private static final String PROC_PHONE_SERVICE = "com.huawei.health:PhoneService";
    private static final String PROC_DAEMON_SERVICE = "com.huawei.health:DaemonService";

    private final XposedModule module;
    private volatile SharedPreferences remotePrefs;
    private volatile ClassLoader athenaLoader;
    private volatile XposedInterface.HookHandle killHandle;
    private final CopyOnWriteArrayList<XposedInterface.HookHandle> loaderHandles = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean killHookInstalled = new AtomicBoolean();

    private SystemAthenaSwipeKeepAliveBridge(XposedModule module, SharedPreferences remotePrefs) {
        this.module = module;
        this.remotePrefs = remotePrefs;
    }

    static SystemAthenaSwipeKeepAliveBridge install(
            XposedModule module, ClassLoader systemLoader, SharedPreferences remotePrefs) {
        if (module == null) return null;
        SystemAthenaSwipeKeepAliveBridge bridge = new SystemAthenaSwipeKeepAliveBridge(module, remotePrefs);
        if (systemLoader != null && bridge.tryHookAthena(systemLoader)) {
            return bridge;
        }
        bridge.armOneShotClassLoaderHook();
        return bridge;
    }

    private void armOneShotClassLoaderHook() {
        try {
            Constructor<?>[] ctors = BaseDexClassLoader.class.getDeclaredConstructors();
            int idx = 0;
            for (Constructor<?> ctor : ctors) {
                Class<?>[] params = ctor.getParameterTypes();
                if (params.length < 1 || params[0] != String.class) continue;
                XposedInterface.HookBuilder builder = module.hook(ctor)
                        .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH);
                if (module.getApiVersion() >= XposedInterface.API_102) {
                    builder.setId(LOADER_HOOK_ID_PREFIX + idx++);
                }
                XposedInterface.HookHandle handle = builder.intercept(chain -> {
                    Object result = chain.proceed();
                    if (closed.get() || killHookInstalled.get()) return result;
                    Object dexPathObj = chain.getArg(0);
                    if (dexPathObj instanceof String dexPath && isAthenaDexPath(dexPath)) {
                        Object self = chain.getThisObject();
                        if (self instanceof ClassLoader cl && tryHookAthena(cl)) {
                            unhookLoaderHandles();
                        }
                    }
                    return result;
                });
                if (handle != null) {
                    loaderHandles.add(handle);
                }
            }
            if (!loaderHandles.isEmpty()) {
                ProbeLog.info("ATHENA_SWIPE_KEEPALIVE_LOADER_ARMED count=" + loaderHandles.size());
            }
        } catch (RuntimeException | LinkageError error) {
            ProbeLog.failure("ATHENA_SWIPE_KEEPALIVE_LOADER_FAILED", error);
        }
    }

    private boolean tryHookAthena(ClassLoader loader) {
        if (loader == null || closed.get() || killHookInstalled.get()) return killHookInstalled.get();
        try {
            Class<?> killUtilsClass = Class.forName(ATHENA_KILL_UTILS_CLASS, false, loader);
            Method killMethod = resolveKillMethod(killUtilsClass);
            if (killMethod == null) {
                ProbeLog.info("ATHENA_SWIPE_KEEPALIVE_METHOD_MISSING");
                return false;
            }
            if (!killHookInstalled.compareAndSet(false, true)) {
                return true;
            }
            XposedInterface.HookBuilder builder = module.hook(killMethod)
                    .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH);
            if (module.getApiVersion() >= XposedInterface.API_102) {
                builder.setId(KILL_HOOK_ID);
            }
            killHandle = builder.intercept(chain -> {
                if (!closed.get() && isEnabled()) {
                    Object procObj = chain.getArg(2);
                    if (procObj instanceof String procName && isProtectedHealthProcess(procName)) {
                        Object reasonObj = chain.getArg(5);
                        Object extraObj = chain.getArg(8);
                        int killReason = reasonObj instanceof Integer v ? v : -1;
                        if (killReason == KILL_REASON_SWIPE_UP && EXTRA_SWIPE_UP.equals(extraObj)) {
                            ProbeLog.info("ATHENA_SWIPE_KEEPALIVE_SKIP proc=" + procName + " pid=" + chain.getArg(0));
                            return Boolean.FALSE;
                        }
                    }
                }
                return chain.proceed();
            });
            athenaLoader = loader;
            ProbeLog.info("ATHENA_SWIPE_KEEPALIVE_ARMED method=" + killMethod.getName());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        } catch (RuntimeException | LinkageError error) {
            killHookInstalled.set(false);
            ProbeLog.failure("ATHENA_SWIPE_KEEPALIVE_INSTALL_FAILED", error);
            return false;
        }
    }

    private static Method resolveKillMethod(Class<?> cls) {
        try {
            Method fast = cls.getDeclaredMethod(
                    ATHENA_KILL_METHOD,
                    int.class, int.class, String.class,
                    int.class, int.class, int.class, int.class,
                    String.class, String.class,
                    Callable.class, Callable.class);
            if (Modifier.isStatic(fast.getModifiers()) && fast.getReturnType() == boolean.class) {
                return fast;
            }
        } catch (NoSuchMethodException ignored) {
            // Fall through to signature scan.
        }
        Method match = null;
        for (Method method : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != boolean.class) continue;
            Class<?>[] p = method.getParameterTypes();
            if (p.length == 11
                    && p[0] == int.class && p[1] == int.class && p[2] == String.class
                    && p[3] == int.class && p[4] == int.class && p[5] == int.class && p[6] == int.class
                    && p[7] == String.class && p[8] == String.class
                    && p[9] == Callable.class && p[10] == Callable.class) {
                if (match != null) return null;
                match = method;
            }
        }
        return match;
    }

    private static boolean isAthenaDexPath(String dexPath) {
        return dexPath.contains("Athena.apk") || dexPath.contains("/Athena/");
    }

    private static boolean isProtectedHealthProcess(String procName) {
        return PROC_PHONE_SERVICE.equals(procName) || PROC_DAEMON_SERVICE.equals(procName);
    }

    private boolean isEnabled() {
        SharedPreferences prefs = remotePrefs;
        if (prefs == null) {
            try {
                prefs = module.getRemotePreferences(WatchLinkPrefs.GROUP);
                remotePrefs = prefs;
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        if (prefs == null) return false;
        try {
            return prefs.getBoolean(WatchLinkPrefs.KEY_HEALTH_SWIPE_KEEPALIVE_ENABLED, false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    ClassLoader capturedLoader() {
        return athenaLoader;
    }

    private void unhookLoaderHandles() {
        for (XposedInterface.HookHandle handle : loaderHandles) {
            try {
                handle.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        loaderHandles.clear();
    }

    void close() {
        if (!closed.compareAndSet(false, true)) return;
        unhookLoaderHandles();
        XposedInterface.HookHandle handle = killHandle;
        killHandle = null;
        if (handle != null) {
            try {
                handle.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        killHookInstalled.set(false);
    }
}
