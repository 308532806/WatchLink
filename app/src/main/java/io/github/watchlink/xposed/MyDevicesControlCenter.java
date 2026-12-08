package io.github.watchlink.xposed;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.compat.HostContract;
import io.github.watchlink.mydevices.ControlCenterPolicy;
import io.github.watchlink.mydevices.MyDevicesWire;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Main MyDevices process only. Hooks copy a list or enqueue work, never query Bluetooth inline. */
@RequiresApi(34)
final class MyDevicesControlCenter implements AutoCloseable {
    private final XposedInterface module;
    private final Context app;
    private final ClassLoader loader;
    private final SharedPreferences prefs;
    private final BooleanSupplier cardEnabled;
    private final Supplier<String> deviceId;
    private final Runnable announce;
    private final ScheduledThreadPoolExecutor worker;
    private final List<XposedInterface.HookHandle> hooks=new ArrayList<>();
    private final AtomicLong lastPull=new AtomicLong(-15_000);
    private final AtomicBoolean refreshQueued=new AtomicBoolean();
    private volatile boolean closed;
    private volatile Object cards;
    private Field cardsField;
    private Method refresh;
    private HostUiStartupGuard guard;
    private SharedPreferences.OnSharedPreferenceChangeListener listener;
    private static final Uri CHANGED=Uri.parse("content://com.oplus.mydevices.DeviceCenterProvider/plugin_device");

    MyDevicesControlCenter(XposedInterface m,Context a,ClassLoader l,SharedPreferences p,
            ScheduledThreadPoolExecutor w,BooleanSupplier enabled,Supplier<String> id,Runnable announce) {
        module=m;app=a;loader=l;prefs=p;worker=w;cardEnabled=enabled;deviceId=id;this.announce=announce;
    }
    void install(String[] sources) {
        if(prefs==null)return;
        guard=HostUiStartupGuard.open(app,prefs,"MYDEVICES_CONTROL");
        if(!guard.allowed())return;
        try {
            var symbols=MyDevicesControlSymbols.resolve(new ApkSymbolCache(app,"mydevices_control"),sources);
            String[] pull=Objects.requireNonNull(symbols.get("pull")).split("#");
            Class<?> control=Class.forName(pull[0],false,loader), settings=Class.forName(Objects.requireNonNull(symbols.get("settings")),false,loader);
            Class<?> cardsType=Class.forName(MyDevicesControlSymbols.CARDS,false,loader);
            Method order=HostContract.declaredInstance(settings,"getOrderList",List.class);
            Method hidden=HostContract.instance(settings,"isDeviceHide",boolean.class,String.class);
            Method query=HostContract.declaredInstance(control,pull[1],Bundle.class,Bundle.class);
            refresh=HostContract.instance(cardsType,"refreshCard",void.class,String.class);
            List<Field> fields=Arrays.stream(control.getDeclaredFields()).filter(f->!Modifier.isStatic(f.getModifiers())&&f.getType()==cardsType).toList();
            if(fields.size()!=1||control.getClassLoader()!=loader||settings.getClassLoader()!=loader)throw new NoSuchFieldException("CONTROL_ABI");
            cardsField=fields.get(0);cardsField.setAccessible(true);
            hooks.add(HealthSyncHooks.hook(module,order,"mydevices.control.pin").intercept(chain->{
                Object result=chain.proceed();
                if(!option(WatchLinkPrefs.KEY_MYDEVICES_PIN)||!(result instanceof List<?> list))return result;
                try {
                    String id=deviceId.get();
                    if(id==null||Boolean.TRUE.equals(hidden.invoke(chain.getThisObject(),id)))return result;
                    return ControlCenterPolicy.pin(list,id);
                } catch (ReflectiveOperationException | RuntimeException unavailable) { return result; }
            }));
            hooks.add(HealthSyncHooks.hook(module,query,"mydevices.control.pull").intercept(chain->{
                try { cards=cardsField.get(chain.getThisObject()); } catch (ReflectiveOperationException ignored) {}
                Object result=chain.proceed();
                if(option(WatchLinkPrefs.KEY_MYDEVICES_PULL_REFRESH))requestFresh();
                return result;
            }));
            listener=(p,key)->{if(WatchLinkPrefs.KEY_MYDEVICES_PIN.equals(key)||WatchLinkPrefs.KEY_MYDEVICES_PULL_REFRESH.equals(key)){
                try{worker.execute(()->{if(!closed){announce.run();refreshNative(true);}});}catch(RuntimeException ignored){}
            }};
            prefs.registerOnSharedPreferenceChangeListener(listener);
            ProbeLog.info("MYDEVICES_CONTROL_READY");
        }catch(Exception e){ProbeLog.failure("MYDEVICES_CONTROL_UNAVAILABLE",e);close();}
        finally{if(!closed)guard.installed();}
    }
    private boolean option(String key) {
        try{return !closed&&cardEnabled.getAsBoolean()&&prefs!=null&&prefs.getBoolean(key,false);}catch(RuntimeException e){return false;}
    }
    private void requestFresh() {
        long now=SystemClock.elapsedRealtime(),old=lastPull.get();
        if(now-old<15_000||!lastPull.compareAndSet(old,now))return;
        try{worker.execute(()->{
            PowerManager power=app.getSystemService(PowerManager.class);
            if(!option(WatchLinkPrefs.KEY_MYDEVICES_PULL_REFRESH)||power==null||!power.isInteractive())return;
            MyDevicesWire.requestPullFromHealth(app,true);
            ProbeLog.info("MYDEVICES_CONTROL_PULL");
        });}catch(RuntimeException ignored){}
    }
    void snapshotChanged() { refreshNative(false); }
    private void refreshNative(boolean optionChanged) {
        if(closed||(!optionChanged&&!option(WatchLinkPrefs.KEY_MYDEVICES_PIN)&&!option(WatchLinkPrefs.KEY_MYDEVICES_PULL_REFRESH)))return;
        if(!refreshQueued.compareAndSet(false,true))return;
        try { worker.schedule(()->{
            refreshQueued.set(false);if(closed)return;
            try {
                String id=deviceId.get();Object manager=cards;
                if(id!=null&&manager!=null&&refresh!=null)refresh.invoke(manager,id);
                app.getContentResolver().notifyChange(CHANGED,null);
            }catch(Exception e){ProbeLog.failure("MYDEVICES_CONTROL_REFRESH_FAILED",e);}
        },300,TimeUnit.MILLISECONDS); }catch(RuntimeException ignored){refreshQueued.set(false);}
    }
    @Override public void close() {
        closed=true;cards=null;
        if(listener!=null&&prefs!=null)prefs.unregisterOnSharedPreferenceChangeListener(listener);
        for(var hook:hooks)try{hook.unhook();}catch(RuntimeException ignored){}
        hooks.clear();if(guard!=null)guard.close();
    }
}
