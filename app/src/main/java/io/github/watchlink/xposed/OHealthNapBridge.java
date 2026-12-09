package io.github.watchlink.xposed;

import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.*;
import java.lang.reflect.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** In-memory, account-bound additions to the native segmented sleep adapter; never alters SleepDayBean. */
@RequiresApi(34)
final class OHealthNapBridge implements AutoCloseable {
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final SharedPreferences prefs;
    private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),
            r->{Thread t=new Thread(r,"WatchLink-naps");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final List<XposedInterface.HookHandle> hooks=new ArrayList<>();
    private final Map<Object,Object> bindings=new WeakHashMap<>();
    private final Map<Object,Owned> models=Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<Object,Projection> projections=new LinkedHashMap<>();
    private final Map<View,DeviceViewState> rowStates=new LinkedHashMap<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{
        if(HealthSyncConfig.ENABLED.equals(k)||HealthSyncConfig.SLEEP.equals(k))main.post(this::restoreAll);
    };
    private Constructor<?> constructor;
    private Field adapterField,itemsField,flagField,totalField,visibleField;
    private Method setter,startGetter,endGetter,style;
    private volatile boolean closed;
    private volatile String projectedAccount="";
    private record Owned(String account,UnstagedNap nap) {}
    private record Snapshot(String account,List<UnstagedNap> naps) {}
    private record Projection(Object adapter,List<?> original,boolean flag,boolean visible,List<DeviceViewState> views) {}
    OHealthNapBridge(XposedInterface module,ClassLoader loader,Context app,SharedPreferences prefs,OHealthUiBridge owner) {
        this.module=module;this.loader=loader;this.app=app;this.prefs=prefs;this.owner=owner;worker.allowCoreThreadTimeOut(true);
    }
    private boolean enabled(){return !closed&&HealthSyncConfig.option(prefs,HealthSyncConfig.ENABLED,false)&&HealthSyncConfig.option(prefs,HealthSyncConfig.SLEEP,false);}
    void install(String[] sources,Method accountGetter)throws Exception {
        var symbols=OHealthNapSymbols.resolve(new ApkSymbolCache(app,"ohealth_naps"),sources);
        if(symbols.size()!=7)throw new IllegalStateException("NAP_CONTRACT_UNAVAILABLE");
        String[] callback=symbols.get("callback").split("#");Class<?> card=host(callback[0]),model=host(symbols.get("total").split("#")[0]);
        constructor=model.getDeclaredConstructor(long.class,ArrayList.class);constructor.setAccessible(true);
        totalField=field(symbols.get("total"));visibleField=field(symbols.get("visible"));
        adapterField=card.getDeclaredField(symbols.get("adapter"));adapterField.setAccessible(true);
        Class<?> adapter=host(OHealthNapSymbols.ADAPTER);
        if(adapterField.getType()!=adapter||totalField.getType()!=int.class||visibleField.getType()!=boolean.class)throw new IllegalStateException("NAP_FIELD_CONTRACT");
        itemsField=uniqueField(adapter,List.class);flagField=uniqueField(adapter,boolean.class);
        var setters=Arrays.stream(adapter.getDeclaredMethods()).filter(m->m.getReturnType()==void.class&&Arrays.equals(m.getParameterTypes(),new Class<?>[]{List.class,boolean.class})).toList();
        if(setters.size()!=1)throw new IllegalStateException("NAP_ADAPTER_CONTRACT");setter=setters.get(0);setter.setAccessible(true);
        startGetter=method(symbols.get("start"));endGetter=method(symbols.get("end"));style=method(symbols.get("style"));
        if(startGetter.getReturnType()!=long.class||endGetter.getReturnType()!=long.class||style.getReturnType()!=void.class)throw new IllegalStateException("NAP_METHOD_CONTRACT");
        Class<?> holder=host("androidx.recyclerview.widget.RecyclerView$ViewHolder");
        Field itemView=holder.getField("itemView");
        hooks.add(HealthSyncHooks.hook(module,accountGetter,"healthsync.nap.account").intercept(chain->{
            Object result=chain.proceed();
            if(!projectedAccount.isEmpty())try {
                Object uid=result==null?null:HostDatabase.call(result,"getSsoid");
                if(!projectedAccount.equals(uid))main.post(this::restoreAll);
            }catch(Exception ignored){main.post(this::restoreAll);}
            return result;
        }));
        for(Method getter:List.of(startGetter,endGetter))hooks.add(HealthSyncHooks.hook(module,getter,"healthsync.nap."+getter.getName()).intercept(chain->{
            Owned own=models.get(chain.getThisObject());return own==null?chain.proceed():getter==startGetter?own.nap.start():own.nap.end();
        }));
        hooks.add(HealthSyncHooks.hook(module,adapter.getDeclaredMethod("onBindViewHolder",holder,int.class),"healthsync.nap.row").intercept(chain->{
            View root=(View)itemView.get(chain.getArg(0));DeviceViewState prior=rowStates.remove(root);if(prior!=null)prior.restore();
            Object result=chain.proceed();
            try {
                List<?> list=(List<?>)itemsField.get(chain.getThisObject());int position=(Integer)chain.getArg(1);
                Owned own=position>=0&&position<list.size()?models.get(list.get(position)):null;
                if(own!=null) {
                    if(enabled()&&own.account.equals(owner.account()))paintRow(root,own.nap);
                    else main.post(this::restoreAll);
                }
            }catch(Exception e){failed("ROW",e);main.post(this::restoreAll);}
            return result;
        }));
        Method bind=card.getDeclaredMethod(callback[1],host("com.heytap.health.sleep.bean.SleepDayBean"));
        hooks.add(HealthSyncHooks.hook(module,bind,"healthsync.nap.card").intercept(chain->{
            Object target=chain.getThisObject(),token=new Object();restore(target);bindings.put(target,token);
            Object result=chain.proceed();
            try {
                if(enabled()&&!owner.family(target)) {
                    long date=((Number)HostDatabase.call(chain.getArg(0),"getCurDayEndTime")).longValue();
                    View root=owner.find(target,"rv_analyze");
                    if(root!=null)worker.execute(()->{
                        try {Snapshot snapshot=load(date);main.post(()->{
                            try {if(enabled()&&bindings.get(target)==token&&root.isAttachedToWindow()&&!owner.family(target)&&snapshot.account.equals(owner.account()))apply(target,date,snapshot);}
                            catch(Exception e){restore(target);failed("BIND",e);}
                        });}catch(Exception e){failed("READ",e);}
                    });
                }
            }catch(Exception e){failed("CAPTURE",e);}
            return result;
        }));
        prefs.registerOnSharedPreferenceChangeListener(listener);
        ProbeLog.info("HEALTH_SYNC_NAP_UI_READY");
    }
    private Snapshot load(long date)throws Exception {
        String account=owner.account();Object day=null;
        for(Object row:owner.read(1052,date,date,account)) {
            Object device=HostDatabase.call(row,"getDeviceUniqueId");
            if(device instanceof String s&&s.matches("WatchLink:[0-9a-f]{64}")&&account.equals(HostDatabase.call(row,"getSsoid"))) {
                if(day!=null)throw new IllegalStateException("SLEEP_DAY_AMBIGUOUS");day=row;
            }
        }
        List<UnstagedNap> naps=new ArrayList<>();
        if(day!=null)for(Object part:(List<?>)HostDatabase.call(day,"getSleepDayFrgDataList")) {
            long known=number(part,"getTotalDeepSleepTime")+number(part,"getTotalLightlySleepTime")+number(part,"getTotalREMSleepTime");
            long duration=number(part,"getTotalSleepTime");
            if(known==0&&duration>0&&duration<=1440)naps.add(new UnstagedNap(number(part,"getSleepInTime"),number(part,"getSleepOutTime"),(int)duration));
        }
        if(!account.equals(owner.account()))throw new IllegalStateException("OPPO_ACCOUNT_CHANGED");
        return new Snapshot(account,UnstagedNap.distinct(naps));
    }
    private void apply(Object card,long date,Snapshot data)throws Exception {
        if(data.naps.isEmpty())return;
        Object adapter=adapterField.get(card);if(adapter==null)return;
        List<?> original=new ArrayList<>((List<?>)itemsField.get(adapter));List<Object> combined=new ArrayList<>(original);
        if(original.size()>32)return;
        for(UnstagedNap nap:data.naps) {
            boolean overlap=false;
            for(Object nativeModel:original) {
                long from=((Number)startGetter.invoke(nativeModel)).longValue(),until=((Number)endGetter.invoke(nativeModel)).longValue();
                if(nap.overlaps(from,until)){overlap=true;break;}
            }
            if(!overlap) {
                Object model=constructor.newInstance(date,new ArrayList<>());totalField.setInt(model,nap.minutes());
                models.put(model,new Owned(data.account,nap));combined.add(model);
            }
        }
        if(combined.size()==original.size())return;
        while(projections.size()>=8)restore(projections.keySet().iterator().next());
        List<DeviceViewState> views=new ArrayList<>();
        for(String id:List.of("tv_title","bt_frag_detail","icCaption")) {View v=owner.find(card,id);if(v!=null)views.add(new DeviceViewState(v));}
        projections.put(card,new Projection(adapter,original,flagField.getBoolean(adapter),visibleField.getBoolean(card),views));
        projectedAccount=data.account;
        TextView title=(TextView)owner.find(card,"tv_title");if(title!=null)title.setText("分段睡眠 · 含未分期小睡");
        // Native fragment details assume stage samples. Keep those actions on native-only cards.
        for(String id:List.of("bt_frag_detail","icCaption")){View v=owner.find(card,id);if(v!=null)v.setVisibility(View.GONE);}
        setter.invoke(adapter,combined,true);visibleField.setBoolean(card,true);style.invoke(card);
        ProbeLog.info("HEALTH_SYNC_NAP_UI_VISIBLE count="+(combined.size()-original.size()));
    }
    private void paintRow(View root,UnstagedNap nap)throws Exception {
        TextView label=(TextView)find(root,"tv_sleep_frg_time"),value=(TextView)find(root,"tv_nap_sleep_time_value");
        if(label==null||value==null)throw new IllegalStateException("NAP_ROW_LAYOUT");
        while(rowStates.size()>=32){var entry=rowStates.entrySet().iterator().next();entry.getValue().restore();rowStates.remove(entry.getKey());}
        rowStates.put(root,new DeviceViewState(root));
        label.setText(time(nap.start())+"–"+time(nap.end())+" · 未分期");label.setVisibility(View.VISIBLE);
        value.setText(nap.minutes()+" 分钟");value.setVisibility(View.VISIBLE);
        for(String id:List.of("rv_sleep_frg","rl_nap_sleep_time")){View v=find(root,id);if(v!=null)v.setVisibility(View.VISIBLE);}
        for(String id:List.of("rl_deep_sleep_time","rl_light_sleep_time","rl_rem_sleep_time","rl_wake_sleep_time","ic_sleep_frg","deep_line","light_line","rem_line","wake_line")) {View v=find(root,id);if(v!=null)v.setVisibility(View.GONE);}
        disableClicks(root);root.setContentDescription(label.getText()+"，"+nap.minutes()+" 分钟");
    }
    private void disableClicks(View v){v.setOnClickListener(null);v.setClickable(false);if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)disableClicks(g.getChildAt(i));}
    private View find(View root,String id){return root.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));}
    private void restore(Object card) {
        Projection p=projections.remove(card);if(p==null)return;
        try {p.views.forEach(DeviceViewState::restore);setter.invoke(p.adapter,p.original,p.flag);visibleField.setBoolean(card,p.visible);style.invoke(card);}
        catch(Exception e){failed("RESTORE",e);}
    }
    private void restoreAll(){projectedAccount="";bindings.clear();rowStates.values().forEach(DeviceViewState::restore);rowStates.clear();for(Object card:new ArrayList<>(projections.keySet()))restore(card);models.clear();}
    private Class<?> host(String name)throws Exception {Class<?> cls=Class.forName(name,false,loader);if(cls.getClassLoader()!=loader)throw new IllegalStateException("NAP_CLASSLOADER");return cls;}
    private Field field(String symbol)throws Exception{String[] s=symbol.split("#");Field f=host(s[0]).getDeclaredField(s[1]);f.setAccessible(true);return f;}
    private Method method(String symbol)throws Exception{String[] s=symbol.split("#");Method m=host(s[0]).getDeclaredMethod(s[1]);m.setAccessible(true);return m;}
    private static Field uniqueField(Class<?> cls,Class<?> type)throws Exception {var fields=Arrays.stream(cls.getDeclaredFields()).filter(f->f.getType()==type&&!Modifier.isStatic(f.getModifiers())).toList();if(fields.size()!=1)throw new IllegalStateException("NAP_FIELD_AMBIGUOUS");Field f=fields.get(0);f.setAccessible(true);return f;}
    private static long number(Object row,String method)throws Exception{return ((Number)HostDatabase.call(row,method)).longValue();}
    private static String time(long ms){return DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));}
    private static void failed(String stage,Exception e){ProbeLog.info("HEALTH_SYNC_NAP_UI_"+stage+"_FAILED error="+e.getClass().getSimpleName());}
    @Override public void close(){closed=true;prefs.unregisterOnSharedPreferenceChangeListener(listener);worker.shutdownNow();main.post(this::restoreAll);for(var hook:hooks)hook.unhook();hooks.clear();}
}
