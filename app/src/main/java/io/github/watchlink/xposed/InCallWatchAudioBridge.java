package io.github.watchlink.xposed;

import android.bluetooth.BluetoothDevice;
import android.content.SharedPreferences;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Unlocks third-party Bluetooth smartwatch audio route switching inside ColorOS InCallUI
 * (com.android.incallui). ColorOS restricts OplusPhoneUtils.isSupportWatchSwitch(BluetoothDevice)
 * to OPPO Watch 4 / AddOnSdk devices even though Telecom and HeadsetService already maintain an
 * active HFP route for connected third-party watches (e.g., Huawei Watch).
 *
 * Scoped strictly to com.android.incallui (no system_server hook, no reboot required). Does not
 * alter automatic incoming-call routing; only allows connected watch devices to appear in the
 * user-initiated in-call audio route switcher when enabled in WatchLink settings.
 */
@RequiresApi(34)
final class InCallWatchAudioBridge {
    private static final String TARGET_CLASS = "com.android.incallui.OplusPhoneUtils";
    private static final String TARGET_METHOD = "isSupportWatchSwitch";
    private static final String HOOK_ID = "incall.watch.audio.switch";

    private final SharedPreferences remotePrefs;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Set<String> loggedAddresses = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile XposedInterface.HookHandle hookHandle;

    private InCallWatchAudioBridge(SharedPreferences remotePrefs) {
        this.remotePrefs = remotePrefs;
    }

    static InCallWatchAudioBridge install(XposedInterface module, ClassLoader loader, SharedPreferences remotePrefs) {
        if (module == null || loader == null) return null;
        InCallWatchAudioBridge bridge = new InCallWatchAudioBridge(remotePrefs);
        try {
            Class<?> phoneUtils = Class.forName(TARGET_CLASS, false, loader);
            Method method = phoneUtils.getDeclaredMethod(TARGET_METHOD, BluetoothDevice.class);
            XposedInterface.HookBuilder builder = module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH);
            if (module.getApiVersion() >= XposedInterface.API_102) {
                builder.setId(HOOK_ID);
            }
            bridge.hookHandle = builder.intercept(chain -> {
                if (bridge.closed.get()) return chain.proceed();
                if (!bridge.isEnabled()) return chain.proceed();
                Object original = chain.proceed();
                if (Boolean.TRUE.equals(original)) return Boolean.TRUE;
                Object arg0 = chain.getArg(0);
                if (arg0 instanceof BluetoothDevice device) {
                    String addr = safeAddress(device);
                    if (addr != null && !addr.isEmpty()) {
                        if (bridge.loggedAddresses.add(addr)) {
                            ProbeLog.info("INCALL_WATCH_AUDIO_ALLOW addr_suffix=" + maskAddress(addr));
                        }
                        return Boolean.TRUE;
                    }
                }
                return original;
            });
            ProbeLog.info("INCALL_WATCH_AUDIO_HOOK_READY enabled=" + bridge.isEnabled());
            return bridge;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            bridge.close();
            ProbeLog.failure("INCALL_WATCH_AUDIO_HOOK_UNAVAILABLE", unavailable);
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

    private static String safeAddress(BluetoothDevice device) {
        try {
            return device.getAddress();
        } catch (SecurityException | RuntimeException ignored) {
            return null;
        }
    }

    private static String maskAddress(String addr) {
        return addr.length() > 5 ? addr.substring(addr.length() - 5) : addr;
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
        loggedAddresses.clear();
    }
}
