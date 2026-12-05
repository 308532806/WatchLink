package io.github.watchlink.xposed;

import androidx.annotation.RequiresApi;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.EcgPayload;
import io.github.watchlink.healthsync.EcgRecord;
import io.github.watchlink.healthsync.HealthSyncConfig;
import io.github.watchlink.healthsync.HostDatabase;
import io.github.watchlink.healthsync.SequenceCodec;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;

/** OHealth 6111100 native ECG history/detail views, with a separate decoder for Huawei samples. */
@RequiresApi(34)
final class OHealthEcgBridge implements AutoCloseable, Application.ActivityLifecycleCallbacks {
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Application app;
    private final SharedPreferences settings;
    private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"WatchLink-ecg-view");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Map<View,Binding> bindings=new WeakHashMap<>();
    private final List<XposedInterface.HookHandle> handles=new ArrayList<>();
    private static final class Binding {final String account;volatile boolean owned;Binding(String account,boolean owned){this.account=account;this.owned=owned;}String account(){return account;}}
    private Method baseSetData;
    private java.lang.reflect.Field pointsField,horizontalOffset;
    private volatile boolean closed;
    OHealthEcgBridge(XposedInterface module,ClassLoader loader,Context app,SharedPreferences settings,OHealthUiBridge owner) {
        this.module=module;this.loader=loader;this.app=(Application)app;this.settings=settings;this.owner=owner;
        worker.allowCoreThreadTimeOut(true);
    }
    private boolean enabled(){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ECG,false);}
    void install()throws Exception {
        Class<?> chart=Class.forName("com.heytap.health.healthecg.view.ECGChart",false,loader);
        var info=app.getApplicationInfo();List<String> sources=new ArrayList<>();sources.add(info.sourceDir);if(info.splitSourceDirs!=null)sources.addAll(List.of(info.splitSourceDirs));
        var symbols=OHealthSymbolResolver.resolve(new ApkSymbolCache(app,"ohealth_ui"),sources.toArray(String[]::new));
        pointsField=chart.getDeclaredField(Objects.requireNonNull(symbols.get("EcgPoints")));pointsField.setAccessible(true);
        horizontalOffset=Class.forName("com.heytap.health.healthecg.ui.ECGDetailHorizontalActivity",false,loader).getDeclaredField(Objects.requireNonNull(symbols.get("EcgHorizontalOffset")));horizontalOffset.setAccessible(true);
        Class<?> record=Class.forName("com.heytap.databaseengine.model.ECGRecord",false,loader);
        baseSetData=Class.forName("com.heytap.health.core.widget.charts.EcgLineChart",false,loader).getDeclaredMethod("setData",ArrayList.class);
        try{installPreview(symbols);}catch(Exception e){ProbeLog.info("HEALTH_SYNC_ECG_PREVIEW_UNAVAILABLE error="+e.getClass().getSimpleName());}
        handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod("setRecordData",record),"healthsync.ecg.record").intercept(chain->{
            View view=(View)chain.getThisObject();Object row=chain.getArg(0);bindings.remove(view);
            if(row==null||!enabled())return chain.proceed();
            String source=(String)HostDatabase.call(row,"getDeviceUniqueId");
            if(source==null||!source.matches("WatchLink:[0-9a-f]{64}"))return chain.proceed();
            String uid=(String)HostDatabase.call(row,"getSsoid");if(uid==null||!uid.equals(owner.account()))return chain.proceed();
            String payload=(String)HostDatabase.call(row,"getData");long timestamp=((Number)HostDatabase.call(row,"getStartTimestamp")).longValue();
            Binding binding=new Binding(uid,true);bindings.put(view,binding);
            worker.execute(()->decode(view,binding,payload,timestamp));return null;
        }));
        // The stock override rewrites the first sample. Bypass it only on our bound charts,
        // including native gain changes which redraw the cached entries.
        handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod("setData",ArrayList.class),"healthsync.ecg.points").intercept(chain->{
            View view=(View)chain.getThisObject();Binding binding=bindings.get(view);
            if(binding==null)return chain.proceed();
            if(!valid(view,binding)){HostDatabase.call(view,"clear");return null;}
            render(view,(ArrayList<?>)chain.getArg(0));return null;
        }));
        for(String name:List.of("ECGDetailActivity","ECGDetailHorizontalActivity")) {
            Class<?> activity=Class.forName("com.heytap.health.healthecg.ui."+name,false,loader);
            handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreateOptionsMenu",android.view.Menu.class),"healthsync.ecg.menu."+name).intercept(chain->{
                Object result=chain.proceed();Activity target=(Activity)chain.getThisObject();
                if(owns(target))((android.view.Menu)chain.getArg(0)).removeItem(id("health_ecg_menu_share"));return result;
            }));
        }
        app.registerActivityLifecycleCallbacks(this);ProbeLog.info("HEALTH_SYNC_ECG_UI_READY");
    }
    private void installPreview(Map<String,String> symbols)throws Exception {
        Class<?> type=Class.forName(Objects.requireNonNull(symbols.get("EcgPreview")),false,loader);
        Method bind=type.getDeclaredMethod("onBindViewHolder",Class.forName("com.heytap.sporthealth.blib.adapter.holder.JViewHolder",false,loader),int.class,List.class,Class.forName("com.heytap.sporthealth.blib.adapter.face.OnViewClickListener",false,loader));
        var timestamps=new ArrayList<java.lang.reflect.Field>();var identifiers=new ArrayList<java.lang.reflect.Field>();
        for(Class<?> c=type;c!=null;c=c.getSuperclass())for(var field:c.getDeclaredFields())if(!java.lang.reflect.Modifier.isStatic(field.getModifiers())){if(field.getType()==long.class){field.setAccessible(true);timestamps.add(field);}else if(field.getType()==String.class){field.setAccessible(true);identifiers.add(field);}}
        if(timestamps.size()!=1)throw new IllegalStateException("ECG_PREVIEW_TIME_CONTRACT");
        handles.add(HealthSyncHooks.hook(module,bind,"healthsync.ecg.preview").intercept(chain->{
            Object result=chain.proceed();View view=(View)HostDatabase.call(chain.getArg(0),"getView",new Class<?>[]{int.class},id("view_health_ecg_home_item_chart"));bindings.remove(view);
            if(!enabled())return result;String uid=owner.account();long timestamp=timestamps.get(0).getLong(chain.getThisObject());Set<String> ids=new HashSet<>();for(var field:identifiers){Object value=field.get(chain.getThisObject());if(value instanceof String s)ids.add(s);}
            Binding binding=new Binding(uid,false);bindings.put(view,binding);
            worker.execute(()->{try{for(Object row:owner.read(1012,timestamp,timestamp,uid)){
                String source=(String)HostDatabase.call(row,"getDeviceUniqueId");if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid"))||!ids.contains(HostDatabase.call(row,"getClientDataId")))continue;
                // ECGRecordStore deliberately clears waveform fields on range reads.
                // Only request a full record after ownership and the list item ID match.
                String recordId=(String)HostDatabase.call(row,"getClientDataId");
                for(Object full:owner.readEcg(timestamp,uid,recordId))if(uid.equals(HostDatabase.call(full,"getSsoid"))&&source.equals(HostDatabase.call(full,"getDeviceUniqueId"))&&recordId.equals(HostDatabase.call(full,"getClientDataId"))&&timestamp==((Number)HostDatabase.call(full,"getStartTimestamp")).longValue()){
                    binding.owned=true;decode(view,binding,(String)HostDatabase.call(full,"getData"),timestamp);return;
                }
            }main.post(()->{if(bindings.get(view)==binding)bindings.remove(view);});}catch(Exception e){ProbeLog.info("HEALTH_SYNC_ECG_PREVIEW_READ_FAILED error="+e.getClass().getSimpleName());}});
            return result;
        }));
    }
    private boolean valid(View view,Binding b) {
        try {Activity a=activity(view);return enabled()&&bindings.get(view)==b&&b.account().equals(owner.account())&&(a==null||!a.isFinishing()&&!a.isDestroyed());}
        catch(Exception e){return false;}
    }
    private void decode(View view,Binding binding,String payload,long timestamp) {
        try {
            // Accept both the native detail result and a stored gzip envelope.
            EcgRecord row=EcgPayload.decode(SequenceCodec.ohealth(payload));if(row.start()!=timestamp)throw new IllegalArgumentException("ECG_TIME");
            var entry=Class.forName("com.github.mikephil.charting.data.Entry",false,loader).getConstructor(float.class,float.class);
            ArrayList<Object> points=new ArrayList<>(row.samples().size());
            // Huawei's own detail/report masks the first 180 settling samples (0.36 s).
            // Preserve all 15,000 samples in storage and leave the same initial chart gap.
            for(int i=180;i<row.samples().size();i++)points.add(entry.newInstance(row.seconds(i),row.millivolts(i)));
            main.post(()->{
                if(!valid(view,binding))return;
                try {
                    boolean detail=pointsField.getDeclaringClass().isInstance(view);if(detail)pointsField.set(view,points);
                    call(view,"setXAxisMinimum",float.class,0f);call(view,"setXAxisMaximum",float.class,detail?30f:6f);
                    if(!detail){call(view,"setStyle",boolean.class,true);call(view,"setDragEnabled",boolean.class,false);call(HostDatabase.call(view,"getXAxis"),"setDrawLabels",boolean.class,false);call(view,"setYAxisMinimum",float.class,-.5f);call(view,"setYAxisMaximum",float.class,.5f);HostDatabase.call(view,"fitScreen");}
                    // The native thumbnail is a fixed excerpt; do not clamp 24 seconds onto its final X.
                    render(view,detail?points:new ArrayList<>(points.subList(0,Math.min(points.size(),6*EcgRecord.RATE-180))));if(detail)HostDatabase.call(HostDatabase.call(view,"getLiveData"),"postValue",new Class<?>[]{Object.class},Boolean.TRUE);
                    Activity a=activity(view);if(detail&&a!=null){decorate(a,row);a.invalidateOptionsMenu();}
                    ProbeLog.info("HEALTH_SYNC_ECG_PAGE_VISIBLE samples="+points.size()+" rate="+EcgRecord.RATE);
                }catch(Throwable e){failed(view,binding,e);}
            });
        }catch(Exception e){main.post(()->failed(view,binding,e));}
    }
    private void render(View view,ArrayList<?> points)throws Throwable {
        if(points.isEmpty()){HostDatabase.call(view,"clear");return;}
        module.getInvoker(baseSetData).invokeSpecial(view,new Object[]{points});
        Object data=HostDatabase.call(view,"getData"),set=HostDatabase.call(data,"getDataSetByIndex",new Class<?>[]{int.class},0);
        Class<?> mode=Class.forName("com.github.mikephil.charting.data.LineDataSet$Mode",false,loader);
        HostDatabase.call(set,"setMode",new Class<?>[]{mode},mode.getField("LINEAR").get(null));
        call(set,"setDrawFilled",boolean.class,false);HostDatabase.call(view,"notifyDataSetChanged");view.invalidate();
    }
    private void failed(View view,Binding binding,Throwable error) {
        if(!valid(view,binding))return;
        try{HostDatabase.call(view,"clear");HostDatabase.call(HostDatabase.call(view,"getLiveData"),"postValue",new Class<?>[]{Object.class},Boolean.FALSE);}catch(Exception ignored){}
        Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();ProbeLog.info("HEALTH_SYNC_ECG_VIEW_FAILED error="+cause.getClass().getSimpleName());
    }
    private void decorate(Activity a,EcgRecord record) {
        View providerNote=a.findViewById(id("tv_ecg_detail_note"));if(providerNote!=null)providerNote.setVisibility(View.GONE);
        if(a.getClass().getName().endsWith("ECGDetailHorizontalActivity"))try{horizontalOffset.setFloat(a,0f);}catch(ReflectiveOperationException ignored){}
        View container=a.findViewById(id("ecg_service_container"));
        if(container instanceof ViewGroup group) {
            group.removeAllViews();TextView note=new TextView(a);note.setText("华为原始结果："+sourceResult(record.sourceResult())+"\n来源：华为运动健康 · 30 秒 · 500 Hz\n保留原始记录，未进行 OPPO 心电分析。");note.setTextSize(14);int pad=Math.round(16*a.getResources().getDisplayMetrics().density);note.setPadding(pad,pad,pad,pad);group.addView(note,new ViewGroup.LayoutParams(-1,-2));
        }
    }
    // Huawei ECG H5 parseEcgType and its Simplified Chinese strings, without re-analysis.
    private static String sourceResult(long code){return switch((int)code){case 1->"窦性心律";case 2->"房性早搏";case 4->"室性早搏";case 8->"房颤";case 16,32,64,128->"不确定";default->"未提供";};}
    private int id(String name){return app.getResources().getIdentifier(name,"id",app.getPackageName());}
    private void call(Object target,String name,Class<?> parameter,Object value)throws Exception {HostDatabase.call(target,name,new Class<?>[]{parameter},value);}
    private Activity activity(View view){Context c=view.getContext();for(int i=0;i<8&&c instanceof ContextWrapper;i++){if(c instanceof Activity a)return a;c=((ContextWrapper)c).getBaseContext();}return null;}
    private boolean owns(Activity a){for(var entry:bindings.entrySet())if(entry.getValue().owned&&activity(entry.getKey())==a)return true;return false;}
    @Override public void onActivityResumed(Activity a){for(var entry:List.copyOf(bindings.entrySet()))if(entry.getValue().owned&&activity(entry.getKey())==a&&!valid(entry.getKey(),entry.getValue()))try{HostDatabase.call(entry.getKey(),"clear");}catch(Exception ignored){}}
    @Override public void onActivityDestroyed(Activity a){bindings.keySet().removeIf(v->activity(v)==a);}
    @Override public void onActivityCreated(Activity a,Bundle b){}
    @Override public void onActivityStarted(Activity a){}
    @Override public void onActivityPaused(Activity a){}
    @Override public void onActivityStopped(Activity a){}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    @Override public void close(){closed=true;worker.shutdownNow();handles.forEach(XposedInterface.HookHandle::unhook);app.unregisterActivityLifecycleCallbacks(this);main.post(()->{for(var entry:bindings.entrySet())if(entry.getValue().owned)try{View v=entry.getKey();HostDatabase.call(v,"clear");if(pointsField.getDeclaringClass().isInstance(v))pointsField.set(v,new ArrayList<>());Activity a=activity(v);if(a!=null&&a.getClass().getName().startsWith("com.heytap.health.healthecg.ui.ECGDetail"))a.finish();}catch(Exception ignored){}bindings.clear();});}
}
