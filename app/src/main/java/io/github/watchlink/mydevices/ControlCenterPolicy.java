package io.github.watchlink.mydevices;

import java.util.ArrayList;
import java.util.List;

public final class ControlCenterPolicy {
    public static List<?> pin(List<?> original, String watchId) {
        if (watchId == null || !watchId.startsWith(MyDevicesCardCodec.DEVICE_ID_PREFIX)
                || original.size() > 256 || original.stream().anyMatch(x -> !(x instanceof String))) return original;
        if (!original.isEmpty() && watchId.equals(original.get(0))) return original;
        ArrayList<String> sorted = new ArrayList<>(); sorted.add(watchId);
        for (Object id : original) if (!watchId.equals(id)) sorted.add((String) id);
        return sorted;
    }
    private ControlCenterPolicy() {}
}
