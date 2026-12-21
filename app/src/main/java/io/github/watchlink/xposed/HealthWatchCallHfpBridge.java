package io.github.watchlink.xposed;

import android.content.SharedPreferences;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Rewrites the trailing HFP-connected-device-count TLV (0x1C 0x01 XX -> 0x1C 0x01 0x00)
 * appended by Huawei Health's incomingCallMessageExtendToHex in :PhoneService.
 * Without this, Huawei watches skip initiating HFP when earbuds are already connected,
 * preventing the watch from appearing in ColorOS InCallUI's audio route switcher.
 */
@RequiresApi(34)
final class HealthWatchCallHfpBridge {
    private static final String TARGET_CLASS = "ocz";
    private static final String TARGET_METHOD = "c";
    private static final String DEVICE_COMMAND_CLASS = "com.huawei.datatype.DeviceCommand";
    private static final String HOOK_ID = "health.watch.call.hfp";

    private final SharedPreferences remotePrefs;
    private final Method getDataContent;
    private final Method setDataContent;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile XposedInterface.HookHandle hookHandle;

    private HealthWatchCallHfpBridge(
            SharedPreferences remotePrefs,
            Method getDataContent,
            Method setDataContent) {
        this.remotePrefs = remotePrefs;
        this.getDataContent = getDataContent;
        this.setDataContent = setDataContent;
    }

    static HealthWatchCallHfpBridge install(
            XposedInterface module,
            ClassLoader loader,
            SharedPreferences remotePrefs) {
        if (module == null || loader == null) return null;
        try {
            Class<?> targetClass = Class.forName(TARGET_CLASS, false, loader);
            Class<?> deviceCommandClass = Class.forName(DEVICE_COMMAND_CLASS, false, loader);
            Method method = targetClass.getDeclaredMethod(TARGET_METHOD, deviceCommandClass);
            if (!deviceCommandClass.equals(method.getReturnType())) {
                ProbeLog.info("HEALTH_WATCH_CALL_HFP_SIGNATURE_MISMATCH");
                return null;
            }
            Method getDataContent = deviceCommandClass.getMethod("getDataContent");
            Method setDataContent = deviceCommandClass.getMethod("setDataContent", byte[].class);

            HealthWatchCallHfpBridge bridge = new HealthWatchCallHfpBridge(remotePrefs, getDataContent, setDataContent);
            XposedInterface.HookBuilder builder = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH);
            if (module.getApiVersion() >= XposedInterface.API_102) {
                builder.setId(HOOK_ID);
            }
            bridge.hookHandle = builder.intercept(chain -> {
                Object result = chain.proceed();
                if (bridge.closed.get() || !bridge.isEnabled() || result == null) return result;
                Object raw = bridge.getDataContent.invoke(result);
                if (!(raw instanceof byte[] data) || data.length < 3) return result;
                int len = data.length;
                if (data[len - 3] == (byte) 0x1C && data[len - 2] == (byte) 0x01) {
                    int originalCount = data[len - 1] & 0xFF;
                    if (originalCount != 0) {
                        byte[] patched = data.clone();
                        patched[len - 1] = 0x00;
                        bridge.setDataContent.invoke(result, (Object) patched);
                        ProbeLog.info("HEALTH_WATCH_CALL_HFP_CLEARED count=" + originalCount);
                    }
                }
                return result;
            });
            ProbeLog.info("HEALTH_WATCH_CALL_HFP_HOOK_READY enabled=" + bridge.isEnabled());
            return bridge;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            ProbeLog.failure("HEALTH_WATCH_CALL_HFP_HOOK_UNAVAILABLE", unavailable);
            return null;
        }
    }

    private boolean isEnabled() {
        SharedPreferences prefs = remotePrefs;
        if (prefs == null) return false;
        try {
            return prefs.getBoolean(WatchLinkPrefs.KEY_INCALL_WATCH_AUDIO_ENABLED, false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    void close() {
        if (!closed.compareAndSet(false, true)) return;
        XposedInterface.HookHandle handle = hookHandle;
        hookHandle = null;
        if (handle != null) {
            try {
                handle.unhook();
            } catch (RuntimeException ignored) {
            }
        }
    }
}
