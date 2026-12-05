package io.github.watchlink.xposed;

import android.app.*;import android.content.*;import android.os.*;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.healthsync.*;
import io.github.watchlink.alarm.probe.ProbeLog;
import java.util.*;import java.util.concurrent.*;

/** Data-backed capability gates. No device identity, BLE capability, or proprietary score is fabricated. */
@RequiresApi(34)
final class OHealthFeatureAccess implements AutoCloseable,Application.ActivityLifecycleCallbacks {
    private final XposedInterface module;private final ClassLoader loader;private final Application app;private final android.content.SharedPreferences settings;private final OHealthUiBridge owner;
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"WatchLink-health-access");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Handler main=new Handler(Looper.getMainLooper());private final List<XposedInterface.HookHandle> hooks=new ArrayList<>();private volatile boolean closed;private volatile Presence presence;private long lastRefresh;
    private record Presence(String account,boolean hrv,boolean wrist,boolean nativeStress){}
    OHealthFeatureAccess(XposedInterface m,ClassLoader l,Context a,android.content.SharedPreferences s,OHealthUiBridge o){module=m;loader=l;app=(Application)a;settings=s;owner=o;worker.allowCoreThreadTimeOut(true);}
    private boolean enabled(String key){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,key,false);}
    void install(Map<String,String> symbols)throws Exception {
        String ref=symbols.get("DevicesAbility");if(ref!=null){String[] p=ref.split("#");Class<?> ability=Class.forName("com.heytap.health.healthbase.ability.DevicesAbilityEnum",false,loader);Object hrv=ability.getField("HRV").get(null),wrist=ability.getField("WRIST_TEMPERATURE").get(null);
            hooks.add(HealthSyncHooks.hook(module,Class.forName(p[0],false,loader).getDeclaredMethod(p[1],ability),"healthsync.imported.capability").intercept(chain->{
                Object result=chain.proceed();Presence data=presence;if(Boolean.TRUE.equals(result)||data==null)return result;
                try{if(!data.account().equals(owner.account()))return result;Object requested=chain.getArg(0);if(requested==hrv&&enabled(HealthSyncConfig.HRV)&&data.hrv()||requested==wrist&&enabled(HealthSyncConfig.WRIST)&&data.wrist())return true;}catch(Exception ignored){}return result;
            }));
        }
        app.registerActivityLifecycleCallbacks(this);refresh(null);
    }
    private void refresh(Activity route){if(closed)return;long now=SystemClock.elapsedRealtime();if(route==null&&now-lastRefresh<30000)return;lastRefresh=now;
        worker.execute(()->{try{
            String uid=owner.account();long until=System.currentTimeMillis(),from=until-366L*86400000;boolean hrv=false,nativeStress=false,wrist=false;
            if(enabled(HealthSyncConfig.HRV))for(Object r:owner.readAllHrv(from,until,uid)){
                if(!uid.equals(HostDatabase.call(r,"getSsoid")))continue;String source=(String)HostDatabase.call(r,"getDataClient");boolean own=source!=null&&source.matches("WatchLink:[0-9a-f]{64}");
                if(own&&(((Number)HostDatabase.call(r,"getAvgHrv")).intValue()>0||((Number)HostDatabase.call(r,"getAvgSleepHrv")).intValue()>0))hrv=true;
                if(!own&&((Number)HostDatabase.call(r,"getStressState")).intValue()>0)nativeStress=true;
            }
            if(enabled(HealthSyncConfig.WRIST)){var data=owner.loadWrist();wrist=!data.points().isEmpty()||!data.body().isEmpty()||owner.hasNightWrist();}
            Presence value=new Presence(uid,hrv,wrist,nativeStress);main.post(()->{try{if(closed||!uid.equals(owner.account()))return;presence=value;
                if(route!=null&&!route.isFinishing()&&!route.isDestroyed()&&enabled(HealthSyncConfig.HRV)&&value.hrv()&&!value.nativeStress()) {
                    Intent intent=new Intent().setClassName(app.getPackageName(),"com.heytap.health.hrv.hrv.HrvHistoryActivity").putExtra("allDay",true).putExtra("currentDayTime",System.currentTimeMillis());route.startActivity(intent);route.finish();ProbeLog.info("HEALTH_SYNC_HRV_NATIVE_ENTRY_ROUTED");
                }
            }catch(Exception ignored){}});
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CAPABILITY_READ_FAILED error="+e.getClass().getSimpleName());}});
    }
    @Override public void onActivityCreated(Activity a,Bundle b){if(a.getClass().getName().equals("com.heytap.health.hrv.ui.detail.StressDetailActivity")&&enabled(HealthSyncConfig.HRV))refresh(a);}
    @Override public void onActivityResumed(Activity a){if(a.getClass().getName().equals("com.heytap.health.main.MainActivity"))refresh(null);}
    @Override public void onActivityStarted(Activity a){} @Override public void onActivityPaused(Activity a){} @Override public void onActivityStopped(Activity a){} @Override public void onActivityDestroyed(Activity a){} @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    @Override public void close(){closed=true;worker.shutdownNow();hooks.forEach(XposedInterface.HookHandle::unhook);hooks.clear();app.unregisterActivityLifecycleCallbacks(this);presence=null;}
}
