package io.github.watchlink.xposed;

import android.view.View;
import io.github.watchlink.healthsync.HostDatabase;
import java.lang.reflect.*;
import java.util.*;

/** Uses the host DeviceInfoItem's own battery composable, including charging and night colors. */
final class OHealthDeviceBattery {
    private final Constructor<?> renderer;
    private final Field content, attach;
    private final Method setContent;
    private final Map<View, Saved> saved = new WeakHashMap<>();
    private static final class Saved {
        final Object state, original;
        final boolean createOnAttach;
        int percent = Integer.MIN_VALUE;
        boolean charging;
        Saved(Object state, Object original, boolean createOnAttach) { this.state = state; this.original = original; this.createOnAttach = createOnAttach; }
    }
    OHealthDeviceBattery(ClassLoader loader, Map<String,String> symbols, Class<?> info) throws Exception {
        renderer = Class.forName(Objects.requireNonNull(symbols.get("DeviceBatteryRenderer")), false, loader).getConstructor(info, int.class);
        String[] ref = Objects.requireNonNull(symbols.get("DeviceBatteryContent")).split("#");
        Class<?> view = Class.forName(ref[0], false, loader);
        content = view.getDeclaredField(ref[1]); content.setAccessible(true);
        String[] flag = Objects.requireNonNull(symbols.get("DeviceBatteryAttach")).split("#");
        attach = Class.forName(flag[0], false, loader).getDeclaredField(flag[1]); attach.setAccessible(true);
        setContent = view.getMethod("setContent", Class.forName("kotlin.jvm.functions.Function2", false, loader));
    }
    void paint(View view, Object info, int percent, boolean charging) throws Exception {
        if(view == null || percent < 0 || percent > 100) return;
        Saved prior = saved.get(view);
        if(prior == null) {
            Object state = content.get(view);
            prior = new Saved(state, HostDatabase.call(state, "getValue"), attach.getBoolean(view));
            saved.put(view, prior);
        }
        if(prior.percent == percent && prior.charging == charging) return;
        setContent.invoke(view, renderer.newInstance(info, percent));
        prior.percent = percent; prior.charging = charging;
    }
    void restore(View view) throws Exception {
        Saved prior = saved.remove(view);
        if(prior == null) return;
        HostDatabase.call(prior.state, "setValue", new Class<?>[]{Object.class}, prior.original);
        if(prior.original == null) HostDatabase.call(view, "disposeComposition");
        attach.setBoolean(view, prior.createOnAttach);
    }
}
