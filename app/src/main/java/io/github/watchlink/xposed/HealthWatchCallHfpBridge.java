package io.github.watchlink.xposed;

import android.content.SharedPreferences;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Rewrites the HFP-connected-device-count TLV (0x1C 0x01 XX -> 0x1C 0x01 0x00)
 * appended by Huawei Health's incomingCallMessageExtendToHex in :PhoneService.
 * Without this, Huawei watches skip initiating HFP when earbuds are already connected,
 * preventing the watch from appearing in ColorOS InCallUI's audio route switcher.
 */
@RequiresApi(34)
final class HealthWatchCallHfpBridge {
    private static final String TARGET_CLASS = "ocz";
    private static final String TARGET_METHOD = "c";
    private static final String PHONE_LIST_MANAGER_CLASS =
            "com.huawei.hwdevice.phoneprocess.mgr.telephony.PhoneListManager";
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
            Class<?> deviceCommandClass = Class.forName(DEVICE_COMMAND_CLASS, false, loader);
            Method method = resolveTargetMethod(loader, deviceCommandClass);
            if (method == null) {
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
                if (bridge.closed.get() || !bridge.isEnabled()) return chain.proceed();
                int beforeLen = -1;
                Object arg0 = chain.getArg(0);
                if (arg0 != null) {
                    Object beforeRaw = bridge.getDataContent.invoke(arg0);
                    if (beforeRaw instanceof byte[] beforeBytes) {
                        beforeLen = beforeBytes.length;
                    }
                }
                Object result = chain.proceed();
                if (result == null) return null;
                Object raw = bridge.getDataContent.invoke(result);
                if (!(raw instanceof byte[] data) || data.length < 3) return result;

                int targetIndex = findHfpCountValueIndex(data, beforeLen);
                if (targetIndex >= 0) {
                    int originalCount = data[targetIndex] & 0xFF;
                    if (originalCount != 0) {
                        byte[] patched = data.clone();
                        patched[targetIndex] = 0x00;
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

    private static Method resolveTargetMethod(ClassLoader loader, Class<?> deviceCommandClass) {
        try {
            Class<?> fastClass = Class.forName(TARGET_CLASS, false, loader);
            Method fastMethod = fastClass.getDeclaredMethod(TARGET_METHOD, deviceCommandClass);
            if (!Modifier.isStatic(fastMethod.getModifiers())
                    && deviceCommandClass.equals(fastMethod.getReturnType())) {
                return fastMethod;
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
        return findViaPhoneListManager(loader, deviceCommandClass);
    }

    private static Method findViaPhoneListManager(ClassLoader loader, Class<?> deviceCommandClass) {
        try {
            Class<?> managerClass = Class.forName(PHONE_LIST_MANAGER_CLASS, false, loader);
            Method matched = null;
            for (Field field : managerClass.getDeclaredFields()) {
                Class<?> fieldType = field.getType();
                if (fieldType.isPrimitive() || fieldType.isArray()) continue;
                String name = fieldType.getName();
                if (name.startsWith("java.") || name.startsWith("android.")) continue;
                for (Method m : fieldType.getDeclaredMethods()) {
                    if (Modifier.isStatic(m.getModifiers())) continue;
                    if (m.getParameterCount() != 1) continue;
                    if (!deviceCommandClass.equals(m.getParameterTypes()[0])) continue;
                    if (!deviceCommandClass.equals(m.getReturnType())) continue;
                    if (matched != null && !matched.equals(m)) return null;
                    matched = m;
                }
            }
            return matched;
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private static int findHfpCountValueIndex(byte[] data, int beforeLen) {
        int len = data.length;
        if (beforeLen >= 0 && beforeLen < len) {
            int pos = beforeLen;
            while (pos + 2 <= len) {
                int tag = data[pos] & 0xFF;
                int vLen = data[pos + 1] & 0xFF;
                if (vLen >= 0x80 || pos + 2 + vLen > len) break;
                if (tag == 0x1C && vLen == 1) {
                    return pos + 2;
                }
                pos += 2 + vLen;
            }
        }
        if (data[len - 3] == (byte) 0x1C && data[len - 2] == (byte) 0x01) {
            return len - 1;
        }
        return -1;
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
