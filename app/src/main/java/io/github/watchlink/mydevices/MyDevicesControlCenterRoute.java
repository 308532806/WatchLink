package io.github.watchlink.mydevices;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import io.github.watchlink.compat.HostContract;

/** MyDevices 17.25.15 ClickEvent ABI. Copy only our activity destination; keep OEM extras/statistics. */
public final class MyDevicesControlCenterRoute {
    public static final String HOST_PACKAGE = "com.heytap.mydevices";
    public static final String PANEL_ACTION = "com.oplus.mydevices.ACTION_DEVICE_DETAILED_PANEL";
    private final Method type, pkg, flags, dataUri, uri, method, params, copy;
    private final Method paramKey, paramFormat, paramCopy;
    private final java.lang.reflect.Constructor<?> paramConstructor;
    private final Object booleanFormat;

    public MyDevicesControlCenterRoute(Class<?> event) throws ReflectiveOperationException {
        this(event, null);
    }

    public MyDevicesControlCenterRoute(Class<?> event, Class<?> param) throws ReflectiveOperationException {
        if (param == null) { paramKey = null; paramFormat = null; paramCopy = null; paramConstructor = null; booleanFormat = null; }
        else {
            paramKey = HostContract.instance(param, "getKey", String.class);
            paramFormat = param.getMethod("getFormat");
            paramConstructor = param.getConstructor(String.class, String.class, paramFormat.getReturnType());
            booleanFormat = paramFormat.getReturnType().getField("BOOLEAN").get(null);
            paramCopy = HostContract.instance(param, "copy", param, String.class, String.class, paramFormat.getReturnType());
        }
        type = HostContract.instance(event, "getType", String.class);
        pkg = HostContract.instance(event, "getPackageName", String.class);
        flags = HostContract.instance(event, "getFlags", int.class);
        dataUri = HostContract.instance(event, "getDataUri", String.class);
        uri = HostContract.instance(event, "getUri", String.class);
        method = HostContract.instance(event, "getMethod", String.class);
        params = HostContract.instance(event, "getParams", List.class);
        copy = HostContract.instance(event, "copy", event, String.class, String.class, String.class, int.class,
                String.class, String.class, String.class, List.class);
    }

    public List<?> redirect(String deviceId, String devicePackage, String modulePackage, List<?> events)
            throws ReflectiveOperationException {
        return redirect(deviceId, devicePackage, modulePackage, HOST_PACKAGE, events);
    }

    public List<?> redirect(String deviceId, String devicePackage, String modulePackage,
                            String targetPackage, List<?> events) throws ReflectiveOperationException {
        if (targetPackage == null || targetPackage.isBlank()) return events;
        if (!modulePackage.equals(devicePackage)
                || MyDevicesPanelIdentity.resolve(deviceId, null, null) == null) return events;
        List<Object> result = new ArrayList<>(events.size());
        boolean changed = false;
        for (Object event : events) {
            if (event != null && "activity".equals(type.invoke(event))
                    && modulePackage.equals(pkg.invoke(event))) {
                result.add(copy.invoke(event, "activity", targetPackage, PANEL_ACTION,
                        flags.invoke(event), dataUri.invoke(event), uri.invoke(event),
                        method.invoke(event), nativePanelParams(targetPackage, deviceId, params.invoke(event))));
                changed = true;
            } else result.add(event);
        }
        return changed ? result : events;
    }
    private Object nativePanelParams(String target, String deviceId, Object values) throws ReflectiveOperationException {
        if (!io.github.watchlink.healthsync.HealthSyncConfig.OHEALTH.equals(target) || paramKey == null || !(values instanceof List<?> list)) return values;
        List<Object> out = new ArrayList<>(list.size() + 1); boolean hasTest = false;
        for (Object param : list) {
            if (param != null && "device_mac_info".equals(paramKey.invoke(param))) {
                out.add(paramCopy.invoke(param, "device_mac_info", deviceId, paramFormat.invoke(param)));
            } else if (param != null && "bundle_test".equals(paramKey.invoke(param))) {
                out.add(paramConstructor.newInstance("bundle_test", "true", booleanFormat)); hasTest = true;
            } else out.add(param);
        }
        // Also protects a cold launch before scope/guards are ready; no persistence in the host.
        if (!hasTest) out.add(paramConstructor.newInstance("bundle_test", "true", booleanFormat));
        return out;
    }
}
