package io.github.watchlink.xposed;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.HealthSyncConfig;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Phone-only sources are paused while health integration is enabled. Host data and permissions are untouched. */
final class OHealthPhoneBridge implements AutoCloseable {
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final SharedPreferences settings;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<XposedInterface.HookHandle> hooks = new ArrayList<>();
    private final Map<View,Hidden> hidden = new WeakHashMap<>(); // Main thread only; values never own Views.
    private final SharedPreferences.OnSharedPreferenceChangeListener preferences = (p,k) -> {
        if (k == null || HealthSyncConfig.ENABLED.equals(k)) main.post(this::configure);
    };
    private volatile boolean closed;
    private boolean listening;
    private Method init;
    private Field serviceReference, sensorField, observerField, registeredField, extendedField;
    private WeakReference<Object> paused = new WeakReference<>(null);

    OHealthPhoneBridge(XposedInterface module, ClassLoader loader, Context app, SharedPreferences settings) {
        this.module=module; this.loader=loader; this.app=app; this.settings=settings;
    }
    private boolean enabled() {
        try { return !closed && HealthSyncConfig.option(settings, HealthSyncConfig.ENABLED, false); }
        catch (RuntimeException e) { return false; }
    }
    synchronized void install(Map<String,String> symbols, boolean ui) throws Exception {
        if (closed) return;
        init = method(symbols, "PhoneStepInit");
        Method register = method(symbols, "PhoneStepRegister"), retry = method(symbols, "PhoneStepRetry");
        Method event = method(symbols, "PhoneStepEvent", android.hardware.SensorEvent.class);
        Method observer = method(symbols, "PhoneStepObserver", boolean.class);
        Class<?> service = init.getDeclaringClass();
        serviceReference = unique(service, WeakReference.class, true);
        sensorField = unique(service, event.getDeclaringClass(), false);
        observerField = unique(service, observer.getDeclaringClass(), false);
        registeredField = unique(service, AtomicBoolean.class, false);
        extendedField = unique(service, boolean.class, false);
        for (var entry : Map.of("init",init, "register",register, "retry",retry, "event",event,
                "observer",observer, "history",method(symbols,"PhoneStepHistory")).entrySet()) {
            hooks.add(HealthSyncHooks.hook(module, entry.getValue(), "healthsync.phone.step." + entry.getKey()).intercept(chain -> {
                if (!enabled()) return chain.proceed();
                if (entry.getKey().equals("init") || entry.getKey().equals("register")) {
                    WeakReference<Object> instance = new WeakReference<>(chain.getThisObject());
                    main.post(() -> { if (enabled()) pause(instance.get()); });
                }
                return null;
            }));
        }
        if (ui) installUi(symbols);
        if (settings != null) { settings.registerOnSharedPreferenceChangeListener(preferences); listening=true; }
        main.post(this::configure);
        ProbeLog.info("HEALTH_SYNC_PHONE_SOURCES_READY ui=" + ui);
    }

    private void installUi(Map<String,String> symbols) throws Exception {
        Class<?> holder = Class.forName("com.heytap.health.base.view.adapter.MultiLayoutAdapter$GeneralViewHolder",false,loader);
        Field itemView = holder.getField("itemView");
        hooks.add(HealthSyncHooks.hook(module,method(symbols,"PhoneStepCardBind",holder,int.class,Context.class),
                "healthsync.phone.step.card").intercept(chain -> {
            Object result = chain.proceed();
            if (!closed) track((View)itemView.get(chain.getArg(0)), true);
            return result;
        }));
        int measure = app.getResources().getIdentifier("heart_measure_card","id",app.getPackageName());
        int records = app.getResources().getIdentifier("cardHeartMeasureRecord","id",app.getPackageName());
        if (measure == 0 || records == 0) throw new NoSuchFieldException("Phone heart card resources");
        hooks.add(HealthSyncHooks.hook(module,method(symbols,"PhoneHeartInit",View.class),
                "healthsync.phone.heart.cards").intercept(chain -> {
            Object result = chain.proceed(); View root = (View)chain.getArg(0);
            if (!closed && root != null) { track(root.findViewById(measure),false); track(root.findViewById(records),false); }
            return result;
        }));
    }

    private void configure() {
        if (closed) return;
        try {
            if (enabled()) {
                Object ref = serviceReference.get(null);
                if (ref instanceof WeakReference<?> weak) pause(weak.get());
            } else resume();
        } catch (Exception e) { failure("CONFIGURE",e); }
        for (var entry : new ArrayList<>(hidden.entrySet())) entry.getValue().apply(entry.getKey(),enabled());
    }

    // Executed outside hook callbacks on the service's main looper; existing registrations are removed too.
    private void pause(Object service) {
        if (!enabled() || service == null || !init.getDeclaringClass().isInstance(service)) return;
        try {
            synchronized (service) {
                SensorManager manager = (SensorManager)app.getSystemService(Context.SENSOR_SERVICE);
                Object sensor = sensorField.get(service);
                if (manager != null && sensor instanceof SensorEventListener listener) {
                    manager.unregisterListener(listener);
                    // The native retry path can own a temporary step-counter listener as well.
                    for (Field f : sensor.getClass().getDeclaredFields())
                        if (!Modifier.isStatic(f.getModifiers()) && SensorEventListener.class.isAssignableFrom(f.getType())) {
                            f.setAccessible(true); Object temporary = f.get(sensor);
                            if (temporary instanceof SensorEventListener l) { manager.unregisterListener(l); f.set(sensor,null); }
                        }
                }
                if (extendedField.getBoolean(service) && observerField.get(service) instanceof ContentObserver observer)
                    app.getContentResolver().unregisterContentObserver(observer);
                extendedField.setBoolean(service,false);
                if (registeredField.get(service) instanceof AtomicBoolean registered) registered.set(false);
                paused = new WeakReference<>(service);
            }
        } catch (Exception e) { failure("PAUSE",e); }
    }
    private void resume() {
        Object service = paused.get(); paused.clear();
        if (service == null || init == null) return;
        try {
            Object ref = serviceReference.get(null);
            // Do not revive an already destroyed service after a switch change or hot reload.
            if (ref instanceof WeakReference<?> weak && weak.get() == service) init.invoke(service);
        } catch (Exception e) { failure("RESUME",e); }
    }

    private void track(View view, boolean collapse) {
        if (view == null || closed) return;
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(() -> track(view,collapse)); return; }
        Hidden state = hidden.get(view);
        if (state == null) { state = new Hidden(view,collapse); hidden.put(view,state); view.addOnAttachStateChangeListener(state); state.observe(view); }
        state.apply(view,enabled());
    }
    private final class Hidden implements ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
        final WeakReference<View> view;
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        final boolean collapse;
        int visibility, height, top, bottom;
        boolean applied;
        Hidden(View v,boolean collapse) { view=new WeakReference<>(v); this.collapse=collapse; }
        void observe(View v) { unobserve(); ViewTreeObserver tree=v.getViewTreeObserver(); tree.addOnGlobalLayoutListener(this); observer=new WeakReference<>(tree); }
        void unobserve() { ViewTreeObserver tree=observer.get(); if(tree!=null&&tree.isAlive())tree.removeOnGlobalLayoutListener(this); observer.clear(); }
        @Override public void onViewAttachedToWindow(View v) { if(!closed){observe(v);apply(v,enabled());} }
        @Override public void onViewDetachedFromWindow(View v) { unobserve(); }
        @Override public void onGlobalLayout() { View v=view.get(); if(v!=null)apply(v,enabled()); }
        void apply(View v,boolean hide) {
            if (v==null) return;
            ViewGroup.LayoutParams lp=v.getLayoutParams();
            if (hide) {
                if (!applied) {
                    visibility=v.getVisibility(); height=lp==null?ViewGroup.LayoutParams.WRAP_CONTENT:lp.height;
                    if(lp instanceof ViewGroup.MarginLayoutParams margins){top=margins.topMargin;bottom=margins.bottomMargin;}
                    applied=true;
                } else if (v.getVisibility()!=View.GONE) visibility=v.getVisibility();
                if(v.getVisibility()!=View.GONE)v.setVisibility(View.GONE);
                if(collapse&&lp!=null){
                    boolean changed=lp.height!=0; lp.height=0;
                    if(lp instanceof ViewGroup.MarginLayoutParams m){changed|=m.topMargin!=0||m.bottomMargin!=0;m.topMargin=0;m.bottomMargin=0;}
                    if(changed)v.setLayoutParams(lp);
                }
            } else if(applied){
                applied=false;v.setVisibility(visibility);
                if(collapse&&lp!=null){lp.height=height;if(lp instanceof ViewGroup.MarginLayoutParams m){m.topMargin=top;m.bottomMargin=bottom;}v.setLayoutParams(lp);}
            }
        }
    }
    private Method method(Map<String,String> symbols,String key,Class<?>...args) throws Exception {
        String value=symbols.get(key);if(value==null)throw new NoSuchMethodException(key);
        String[] parts=value.split("#");Class<?> cls=Class.forName(parts[0],false,loader);
        if(cls.getClassLoader()!=loader)throw new IllegalStateException("Phone source defining loader");
        Method method=cls.getDeclaredMethod(parts[1],args);
        if(method.getReturnType()!=void.class)throw new NoSuchMethodException(key);
        method.setAccessible(true);return method;
    }
    private static Field unique(Class<?> cls,Class<?> type,boolean isStatic) throws Exception {
        List<Field> fields=Arrays.stream(cls.getDeclaredFields()).filter(f->f.getType()==type&&Modifier.isStatic(f.getModifiers())==isStatic).collect(java.util.stream.Collectors.toList());
        if(fields.size()!=1)throw new NoSuchFieldException("Phone source field shape");
        Field result=fields.get(0);result.setAccessible(true);return result;
    }
    private static void failure(String action,Exception e){ProbeLog.info("HEALTH_SYNC_PHONE_"+action+"_FAILED error="+e.getClass().getSimpleName());}
    @Override public synchronized void close() {
        closed=true;
        if(listening&&settings!=null){try{settings.unregisterOnSharedPreferenceChangeListener(preferences);}catch(RuntimeException ignored){}listening=false;}
        for(var hook:hooks)try{hook.unhook();}catch(RuntimeException ignored){}hooks.clear();main.removeCallbacksAndMessages(null);
        main.post(()->{
            for(var entry:new ArrayList<>(hidden.entrySet())) {
                View v=entry.getKey();Hidden h=entry.getValue();
                h.unobserve();v.removeOnAttachStateChangeListener(h);
                h.apply(v,false);
            }
            hidden.clear();resume();
        });
    }
}
