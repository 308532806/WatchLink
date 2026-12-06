package io.github.watchlink.xposed;

import android.app.Activity;
import android.content.*;
import android.os.*;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import java.lang.reflect.*;
import java.util.*;

/** Same-UID, process-local home-card refresh after the native database writer completes. */
@RequiresApi(34)
final class OHealthHomeRefreshBridge implements AutoCloseable {
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final OHealthMetricCards metrics;
    private final Runnable capabilitiesChanged;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<Object,Boolean> cards=new WeakHashMap<>();
    private final List<XposedInterface.HookHandle> handles=new ArrayList<>();
    private final List<Field> activities=new ArrayList<>();
    private Method refresh;
    private BroadcastReceiver receiver;
    private volatile boolean closed;
    private final Runnable refreshTask=this::refreshCards;

    OHealthHomeRefreshBridge(XposedInterface module,ClassLoader loader,Context app,OHealthMetricCards metrics,Runnable capabilitiesChanged) {
        this.module=module;this.loader=loader;this.app=app;this.metrics=metrics;this.capabilitiesChanged=capabilitiesChanged;
    }
    void install(Map<String,String> symbols)throws Exception {
        for(String key:List.of("HomeBaseCard","HomeBaseCardBind","HomeBaseCardRefresh","HomeCardClasses"))
            if(!symbols.containsKey(key))throw new IllegalStateException("HOME_CARD_CONTRACT_MISSING");
        Class<?> base=Class.forName(symbols.get("HomeBaseCard"),false,loader);
        Class<?> activity=Class.forName("androidx.fragment.app.FragmentActivity",false,loader);
        for(Field f:base.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.getType()==activity){f.setAccessible(true);activities.add(f);}
        if(activities.isEmpty())throw new IllegalStateException("HOME_CARD_ACTIVITY_MISSING");
        refresh=base.getDeclaredMethod(symbols.get("HomeBaseCardRefresh"));refresh.setAccessible(true);
        Class<?>[] args={Class.forName("androidx.recyclerview.widget.RecyclerView$ViewHolder",false,loader),int.class,Context.class};
        Set<Class<?>> types=new LinkedHashSet<>();types.add(base);
        for(String name:symbols.get("HomeCardClasses").split(";"))types.add(Class.forName(name,false,loader));
        for(Class<?> type:types) {
            Method bind;
            try {bind=type.getDeclaredMethod(symbols.get("HomeBaseCardBind"),args);}
            catch(NoSuchMethodException inherited){continue;}
            if(Modifier.isAbstract(bind.getModifiers()))continue;
            handles.add(HealthSyncHooks.hook(module,bind,"healthsync.home.card.bind."+type.getName()).intercept(chain->{
                Object result=chain.proceed();synchronized(cards){if(!closed)cards.put(chain.getThisObject(),Boolean.TRUE);}return result;
            }));
        }
        receiver=new BroadcastReceiver(){@Override public void onReceive(Context context,Intent intent){
            if(closed||!HealthSyncBridge.ACTION_SYNC_COMPLETED.equals(intent.getAction())
                    ||getSentFromUid()!=android.os.Process.myUid()||intent.getIntExtra("changedMask",0)==0)return;
            capabilitiesChanged.run();main.removeCallbacks(refreshTask);main.postDelayed(refreshTask,300);
        }};
        app.registerReceiver(receiver,new IntentFilter(HealthSyncBridge.ACTION_SYNC_COMPLETED),Context.RECEIVER_NOT_EXPORTED);
        ProbeLog.info("HEALTH_SYNC_HOME_REFRESH_READY hooks="+handles.size());
    }
    private void refreshCards() {
        if(closed)return;List<Object> live;synchronized(cards){live=new ArrayList<>(cards.keySet());}
        int refreshed=0;
        for(Object card:live)try {
            if(closed)return;boolean active=true;
            for(Field f:activities){Object value=f.get(card);if(!(value instanceof Activity a)||a.isFinishing()||a.isDestroyed()){active=false;break;}}
            if(!active){synchronized(cards){cards.remove(card);}continue;}
            refresh.invoke(card);refreshed++;
        }catch(Throwable error){ProbeLog.info("HEALTH_SYNC_HOME_CARD_REFRESH_FAILED error="+error.getClass().getSimpleName());}
        if(!closed&&metrics!=null)metrics.invalidateAndRefresh();
        ProbeLog.info("HEALTH_SYNC_HOME_REFRESHED cards="+refreshed);
    }
    @Override public void close() {
        closed=true;main.removeCallbacksAndMessages(null);
        if(receiver!=null){try{app.unregisterReceiver(receiver);}catch(RuntimeException ignored){}receiver=null;}
        for(var h:handles)h.unhook();handles.clear();synchronized(cards){cards.clear();}
    }
}
