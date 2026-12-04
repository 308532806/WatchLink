package io.github.watchlink.xposed;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.HealthSyncConfig;
import io.github.watchlink.healthsync.HostDatabase;
import java.lang.reflect.Field;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Native sleep cards receive honest supplements for unstaged naps and nightly breathing averages. */
final class OHealthUiBridge implements AutoCloseable {
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final SharedPreferences settings;
    private final List<XposedInterface.HookHandle> handles=new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"WatchLink-health-ui-read");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Map<Object,Object> bindings=new WeakHashMap<>();
    private final Map<Object,List<Restore>> restores=new WeakHashMap<>();
    private record WristPoint(long time,int value) {}
    private record WristSnapshot(String account,List<WristPoint> points) {}
    private record Visual(View view,int visibility,CharSequence text) {
        void restore(){view.setVisibility(visibility);if(view instanceof TextView label)label.setText(text);}
    }
    private final Map<Object,WristSnapshot> wristData=new WeakHashMap<>();
    private final Map<Object,List<Visual>> wristVisuals=new WeakHashMap<>();
    private volatile boolean closed;
    private final ThreadLocal<Boolean> scaleCard=ThreadLocal.withInitial(()->false);
    private java.lang.reflect.Method accountGetter;
    private record Restore(TextView text,CharSequence value,int visibility,View row,int rowVisibility,View.OnClickListener click) {
        void restore() { text.setText(value); text.setVisibility(visibility); row.setVisibility(rowVisibility); row.setOnClickListener(click); }
    }
    private record Supplement(String account,String naps,int napCount,Integer breath,Integer hrv,long date) {}
    OHealthUiBridge(XposedInterface module,ClassLoader loader,Context app,SharedPreferences settings) {
        this.module=module; this.loader=loader; this.app=app; this.settings=settings; worker.allowCoreThreadTimeOut(true);
    }
    void install() {
        try {
            if(app.getPackageManager().getPackageInfo(app.getPackageName(),0).getLongVersionCode()!=6111100L) return;
            var info=app.getApplicationInfo(); List<String> sources=new ArrayList<>(); sources.add(info.sourceDir);
            if(info.splitSourceDirs!=null) sources.addAll(List.of(info.splitSourceDirs));
            var symbols=OHealthSymbolResolver.resolve(new ApkSymbolCache(app,"ohealth_ui"),sources.toArray(String[]::new));
            String[] accountSymbol=symbols.get("UiAccount").split("#");
            accountGetter=Class.forName(accountSymbol[0],false,loader).getDeclaredMethod(accountSymbol[1]);
            // The native day card only opens composition details for rendering categories 2/3.
            // mm.j already infers category 3 for a non-empty modern bodyCompositionDetail.
            // Apply that same presentation rule to our records; the stored/cloud source stays unset.
            Class<?> dayCard=Class.forName("com.heytap.health.bodyfat.ui.frg.BodyfatDayFragment",false,loader);
            Class<?>[] parameters={ArrayList.class,List.class,int.class,int.class,
                    Class.forName("com.heytap.databaseengine.model.weight.FamilyMemberInfo",false,loader),
                    Class.forName("kotlin.jvm.functions.Function1",false,loader),Class.forName("androidx.compose.runtime.Composer",false,loader),int.class};
            var candidates=Arrays.stream(dayCard.getDeclaredMethods()).filter(m->Arrays.equals(m.getParameterTypes(),parameters)).toList();
            if(candidates.size()==2)for(var candidate:candidates)handles.add(module.hook(candidate).setId("healthsync.scale.card."+candidate.getName()).intercept(chain->{
                boolean prior=scaleCard.get();scaleCard.set(true);
                try{return chain.proceed();}finally{if(prior)scaleCard.set(true);else scaleCard.remove();}
            }));
            ProbeLog.info("HEALTH_SYNC_SCALE_UI_READY cards="+candidates.size());
            Class<?> weight=Class.forName("com.heytap.databaseengine.model.weight.WeightBodyFat",false,loader);
            handles.add(module.hook(weight.getDeclaredMethod("getSource")).setId("healthsync.scale.presentation").intercept(chain->{
                Object result=chain.proceed(),row=chain.getThisObject();
                if(result==null&&!closed&&scaleCard.get()&&settings.getBoolean(HealthSyncConfig.SCALE,false)) {
                    try {
                    String source=(String)HostDatabase.call(row,"getDeviceUniqueId");
                    if(source!=null&&source.matches("WatchLink:[0-9a-f]{64}")&&account().equals(HostDatabase.call(row,"getSsoid"))
                            &&account().equals(HostDatabase.call(row,"getUserTagId"))) {
                        String detail=(String)HostDatabase.call(row,"getBodyCompositionDetail");
                        if(detail!=null&&detail.contains("\"bodyComposition\""))return Integer.valueOf(3);
                    }
                    } catch(Exception ignored) { /* Keep native rendering if the account is changing. */ }
                }
                return result;
            }));
            Class<?> bean=Class.forName("com.heytap.health.sleep.bean.SleepDayBean",false,loader);
            for(var entry:symbols.entrySet()) {
                if(!entry.getKey().equals("SleepSignsCard")&&!entry.getKey().equals("SleepDayViewPageCard"))continue;
                String[] symbol=entry.getValue().split("#");
                var method=Class.forName(symbol[0],false,loader).getDeclaredMethod(symbol[1],bean);
                boolean signs=entry.getKey().equals("SleepSignsCard");
                handles.add(module.hook(method).setId("healthsync.sleep."+entry.getKey()).intercept(chain->{
                    Object card=chain.getThisObject(), value=chain.getArg(0), token=new Object();
                    restore(card); bindings.put(card,token);
                    Object result=chain.proceed();
                    if(!closed && settings.getBoolean(HealthSyncConfig.SLEEP,false) && !family(card)) {
                        long date=((Number)HostDatabase.call(value,"getCurDayEndTime")).longValue();
                        View root=find(card,signs?"rvBreathRate":"tv_from_phone");
                        if(root!=null) worker.execute(()-> {
                            try {
                                Supplement supplement=load(date);
                                main.post(()-> { if(!closed && bindings.get(card)==token && root.isAttachedToWindow()
                                        && settings.getBoolean(HealthSyncConfig.SLEEP,false)) {
                                    try { if(supplement.account().equals(account()))paint(card,signs,supplement); } catch(Exception ignored) {}
                                } });
                            } catch(Exception e) { Throwable cause=e; while(cause.getCause()!=null)cause=cause.getCause();
                                ProbeLog.info("HEALTH_SYNC_UI_READ_FAILED error="+cause.getClass().getSimpleName()+" at="+(cause.getStackTrace().length>0?cause.getStackTrace()[0]:"unknown")); }
                        });
                    }
                    return result;
                }));
            }
            installWristCard(symbols);
            ProbeLog.info("HEALTH_SYNC_UI_READY");
        } catch(Exception e) { ProbeLog.info("HEALTH_SYNC_UI_UNAVAILABLE error="+e.getClass().getSimpleName()); }
    }
    private void installWristCard(Map<String,String> symbols) {
        try {
            String name=symbols.get("WristTemperatureCard");if(name==null)return;
            Class<?> cardType=Class.forName(name,false,loader);
            Class<?> holder=Class.forName("androidx.recyclerview.widget.RecyclerView$ViewHolder",false,loader);
            var bind=Arrays.stream(cardType.getDeclaredMethods()).filter(m->m.getReturnType()==void.class
                    &&Arrays.equals(m.getParameterTypes(),new Class<?>[]{holder,int.class,Context.class})).toList();
            var click=Arrays.stream(cardType.getDeclaredMethods()).filter(m->m.getReturnType()==void.class
                    &&Arrays.equals(m.getParameterTypes(),new Class<?>[]{Context.class})).toList();
            if(bind.size()!=1||click.size()!=1)throw new IllegalStateException("WRIST_CARD_CONTRACT");
            handles.add(module.hook(bind.get(0)).setId("healthsync.wrist.card").intercept(chain->{
                Object card=chain.getThisObject(),token=new Object(); restoreWrist(card);bindings.put(card,token);
                Object result=chain.proceed();
                if(!closed&&settings.getBoolean(HealthSyncConfig.WRIST,false)) {
                    View root=commonCard(card);
                    if(root!=null)worker.execute(()->{
                        try {
                            WristSnapshot snapshot=loadWrist();
                            main.post(()->{
                                try {
                                    if(!closed&&bindings.get(card)==token&&root.isAttachedToWindow()
                                            &&settings.getBoolean(HealthSyncConfig.WRIST,false)&&snapshot.account().equals(account())&&!snapshot.points().isEmpty()) {
                                        List<Visual> visuals=new ArrayList<>(); snapshotViews(root,visuals); wristVisuals.put(card,visuals);wristData.put(card,snapshot);
                                        WristPoint latest=snapshot.points().get(snapshot.points().size()-1);
                                        HostDatabase.call(root,"setDataModel",new Class<?>[]{String.class},"手腕温度");
                                        HostDatabase.call(root,"setDataContent",new Class<?>[]{CharSequence.class},String.format(Locale.getDefault(),"%.2f ℃",latest.value()/100.0));
                                        HostDatabase.call(root,"setDataNotice",new Class<?>[]{String.class},time(latest.time())+" · 单次测量");
                                        ProbeLog.info("HEALTH_SYNC_WRIST_CARD_VISIBLE count="+snapshot.points().size());
                                    }
                                }catch(Exception e){ProbeLog.info("HEALTH_SYNC_WRIST_UI_FAILED error="+e.getClass().getSimpleName());}
                            });
                        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_WRIST_READ_FAILED error="+e.getClass().getSimpleName());}
                    });
                }
                return result;
            }));
            handles.add(module.hook(click.get(0)).setId("healthsync.wrist.history").intercept(chain->{
                WristSnapshot snapshot=wristData.get(chain.getThisObject());
                try {
                    if(snapshot!=null&&!closed&&settings.getBoolean(HealthSyncConfig.WRIST,false)&&snapshot.account().equals(account())) {
                        Context context=(Context)chain.getArg(0);
                        if(context!=null) {
                            StringBuilder message=new StringBuilder("华为运动健康的皮肤温度测量。尚无睡眠基线，不生成相对变化曲线。\n");
                            List<WristPoint> points=snapshot.points();
                            for(int i=points.size()-1;i>=Math.max(0,points.size()-100);i--) {
                                WristPoint point=points.get(i);
                                message.append('\n').append(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").format(Instant.ofEpochMilli(point.time()).atZone(ZoneId.systemDefault())))
                                        .append("  ").append(String.format(Locale.getDefault(),"%.2f ℃",point.value()/100.0));
                            }
                            if(points.size()>100)message.append("\n显示最近 100 次测量");
                            new AlertDialog.Builder(context).setTitle("腕温 · 皮肤温度").setMessage(message).setPositiveButton("完成",null).show();
                            return null;
                        }
                    }
                }catch(Exception ignored){}
                return chain.proceed();
            }));
            ProbeLog.info("HEALTH_SYNC_WRIST_UI_READY");
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_WRIST_UI_UNAVAILABLE error="+e.getClass().getSimpleName());}
    }
    private WristSnapshot loadWrist() throws Exception {
        String uid=account();long until=System.currentTimeMillis();List<WristPoint> points=new ArrayList<>();
        for(Object row:read(1063,until-7L*86400000,until,uid)) {
            String source=(String)HostDatabase.call(row,"getDataClient");
            if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid")))continue;
            int value=(int)number(row,"getValue");
            if(value>=2000&&value<=4200&&number(row,"getBaseLine")==0&&number(row,"getConfidence")==0)
                points.add(new WristPoint(number(row,"getStartTimestamp"),value));
        }
        points.sort(Comparator.comparingLong(WristPoint::time));
        if(!uid.equals(account()))throw new IllegalStateException("OPPO_ACCOUNT_CHANGED");
        return new WristSnapshot(uid,List.copyOf(points));
    }
    private View commonCard(Object card) throws Exception {
        for(Class<?> c=card.getClass();c!=null;c=c.getSuperclass())for(Field f:c.getDeclaredFields())
            if(f.getType().getName().equals("com.heytap.health.main.card.common.HealthCommonCardView")) {f.setAccessible(true);return (View)f.get(card);}
        return null;
    }
    private void snapshotViews(View view,List<Visual> states) {
        states.add(new Visual(view,view.getVisibility(),view instanceof TextView label?label.getText():null));
        if(view instanceof android.view.ViewGroup group)for(int i=0;i<group.getChildCount();i++)snapshotViews(group.getChildAt(i),states);
    }
    private void restoreWrist(Object card){var states=wristVisuals.remove(card);if(states!=null)for(var state:states)state.restore();wristData.remove(card);}
    private boolean family(Object card) throws Exception {
        Class<?> fragment=Class.forName("com.heytap.health.sleep.day.SleepHistoryDayFragment",false,loader);
        boolean found=false;
        for(Class<?> c=card.getClass();c!=null;c=c.getSuperclass()) for(Field f:c.getDeclaredFields()) {
            if(java.lang.reflect.Modifier.isStatic(f.getModifiers())||f.getType().isPrimitive())continue;
            f.setAccessible(true); Object value=f.get(card);
            if(fragment.isInstance(value)) { found=true; if(HostDatabase.call(value,"getLazyGetFamilyConfig")!=null)return true; }
        }
        return !found;
    }
    private String account() throws Exception {
        String uid=(String)HostDatabase.call(accountGetter.invoke(null),"getSsoid");
        if(uid==null||uid.isBlank()||uid.equals("0")||uid.startsWith("com.")) throw new IllegalStateException("OPPO_LOGIN_REQUIRED");
        return uid;
    }
    private List<?> read(int table,long start,long end,String account) throws Exception {
        Class<?> option=Class.forName("com.heytap.databaseengine.option.DataReadOption",false,loader);
        Object request=option.getConstructor().newInstance();
        HostDatabase.call(request,"setSsoid",new Class<?>[]{String.class},account);
        HostDatabase.call(request,"setStartTime",new Class<?>[]{long.class},start);
        HostDatabase.call(request,"setEndTime",new Class<?>[]{long.class},end);
        HostDatabase.call(request,"setDataTable",new Class<?>[]{int.class},table);
        HostDatabase.call(request,"setGroupUnitType",new Class<?>[]{int.class},0);
        Object api=Class.forName("com.heytap.databaseengine.api.SportHealthDataAPI",false,loader).getMethod("getInstance").invoke(null);
        Object result=HostDatabase.call(api,"readSportHealthData",new Class<?>[]{option},request);
        result=HostDatabase.call(result,"timeout",new Class<?>[]{long.class,TimeUnit.class},10L,TimeUnit.SECONDS);
        result=HostDatabase.call(result,"blockingFirst");
        if(((Number)HostDatabase.call(result,"getErrorCode")).intValue()!=0) throw new IllegalStateException("OPPO_READ_FAILED");
        Object rows=HostDatabase.call(result,"getObj"); return rows instanceof List<?> list?list:List.of();
    }
    private Supplement load(long date) throws Exception {
        String uid=account(); Object day=null;
        for(Object row:read(1052,date,date,uid)) {
            String device=(String)HostDatabase.call(row,"getDeviceUniqueId");
            if(device!=null&&device.matches("WatchLink:[0-9a-f]{64}") && uid.equals(HostDatabase.call(row,"getSsoid"))) {
                if(day!=null) throw new IllegalStateException("SLEEP_DAY_AMBIGUOUS"); day=row;
            }
        }
        if(day==null)return new Supplement(uid,"",0,null,null,date);
        String device=(String)HostDatabase.call(day,"getDeviceUniqueId");
        StringBuilder naps=new StringBuilder(); int count=0;
        for(Object part:(List<?>)HostDatabase.call(day,"getSleepDayFrgDataList")) {
            long total=number(part,"getTotalSleepTime"),known=number(part,"getTotalDeepSleepTime")+number(part,"getTotalLightlySleepTime")+number(part,"getTotalREMSleepTime");
            if(total<=known)continue;
            if(naps.length()>0)naps.append('\n');
            naps.append(time(number(part,"getSleepInTime"))).append("–").append(time(number(part,"getSleepOutTime")))
                    .append("：").append(total-known).append(" 分钟（未分期）"); count++;
        }
        Object mainSleep=HostDatabase.call(day,"getSleepMainData");
        long end=mainSleep==null?number(day,"getSleepOutTime"):number(mainSleep,"getSleepOutTime");
        Integer breath=null;
        for(Object row:read(1049,date-24L*3600000,date,uid)) if(device.equals(HostDatabase.call(row,"getDeviceUniqueId"))
                && number(row,"getDataTimestamp")==end) {
            Object value=HostDatabase.call(row,"getBasalBreathe");
            if(value instanceof Number n && n.intValue()>=60 && n.intValue()<=500) breath=n.intValue();
        }
        if(!uid.equals(account())) throw new IllegalStateException("OPPO_ACCOUNT_CHANGED");
        Integer hrv=settings.getBoolean(HealthSyncConfig.HRV,false)?0:null;
        return new Supplement(uid,naps.toString(),count,breath,hrv,date);
    }
    private void paint(Object card,boolean signs,Supplement value) {
        try {
            if(signs && value.hrv()!=null && settings.getBoolean(HealthSyncConfig.HRV,false)) {
                View row=find(card,"rvHrv"); TextView text=(TextView)find(card,"tvHrvValue");
                if(row!=null&&text!=null) {
                    remember(card,text,row); text.setText("查看全天 HRV");
                    List<TextView> labels=new ArrayList<>(); collectLabels(row,text,labels);
                    if(labels.size()==1) { TextView label=labels.get(0); remember(card,label,label); label.setText("全天 HRV"); }
                    text.setVisibility(View.VISIBLE); row.setVisibility(View.VISIBLE);
                    row.setOnClickListener(v->{
                        try {
                            if(!value.account().equals(account())||!settings.getBoolean(HealthSyncConfig.HRV,false))return;
                            android.content.Intent intent=new android.content.Intent().setClassName(app.getPackageName(),
                                    "com.heytap.health.hrv.hrv.HrvHistoryActivity");
                            intent.putExtra("allDay",true).putExtra("currentDayTime",value.date());
                            v.getContext().startActivity(intent);
                        } catch(Exception e) { ProbeLog.info("HEALTH_SYNC_HRV_OPEN_FAILED error="+e.getClass().getSimpleName()); }
                    });
                    ProbeLog.info("HEALTH_SYNC_UI_HRV_VISIBLE");
                }
            }
            if(signs && value.breath()!=null) {
                View row=find(card,"rvBreathRate"); TextView text=(TextView)find(card,"tvBreathRateValue");
                if(row==null||text==null)return;
                remember(card,text,row);
                String average=String.format(Locale.getDefault(),"%.1f",value.breath()/10.0);
                text.setText("平均 "+average+" 次/分"); text.setVisibility(View.VISIBLE); row.setVisibility(View.VISIBLE);
                row.setOnClickListener(v->new AlertDialog.Builder(v.getContext()).setTitle("睡眠平均呼吸率")
                        .setMessage(average+" 次/分钟\n\n华为运动健康提供的整晚平均值；没有逐分钟明细。")
                        .setPositiveButton("完成",null).show());
                ProbeLog.info("HEALTH_SYNC_UI_AVERAGE_VISIBLE");
            } else if(!signs && value.napCount()>0) {
                TextView text=(TextView)find(card,"tv_from_phone"); if(text==null)return;
                remember(card,text,text); text.setText("另有未分期小睡 "+value.napCount()+" 段 · 查看时长"); text.setVisibility(View.VISIBLE);
                text.setOnClickListener(v->new AlertDialog.Builder(v.getContext()).setTitle("未分期小睡")
                        .setMessage(value.naps()+"\n\n这些记录计入睡眠日汇总，不填充为浅睡或其他分期。")
                        .setPositiveButton("完成",null).show());
                ProbeLog.info("HEALTH_SYNC_UI_NAPS_VISIBLE count="+value.napCount());
            }
        } catch(Exception e) { ProbeLog.info("HEALTH_SYNC_UI_BIND_FAILED error="+e.getClass().getSimpleName()); }
    }
    private void collectLabels(View view,TextView value,List<TextView> result) {
        if(view instanceof TextView text && text!=value && text.getText().length()>0) result.add(text);
        if(view instanceof android.view.ViewGroup group)for(int i=0;i<group.getChildCount();i++)collectLabels(group.getChildAt(i),value,result);
    }
    private void remember(Object card,TextView text,View row) throws Exception {
        Field info=View.class.getDeclaredField("mListenerInfo"); info.setAccessible(true); Object listeners=info.get(row);
        View.OnClickListener click=null;
        if(listeners!=null) { Field f=listeners.getClass().getDeclaredField("mOnClickListener"); f.setAccessible(true); click=(View.OnClickListener)f.get(listeners); }
        restores.computeIfAbsent(card,k->new ArrayList<>()).add(new Restore(text,text.getText(),text.getVisibility(),row,row.getVisibility(),click));
    }
    private void restore(Object card) { var old=restores.remove(card); if(old!=null)for(var r:old)r.restore(); }
    private View find(Object card,String name) throws Exception {
        int id=app.getResources().getIdentifier(name,"id",app.getPackageName()); if(id==0)return null;
        for(Class<?> c=card.getClass();c!=null;c=c.getSuperclass()) for(Field f:c.getDeclaredFields()) if(View.class.isAssignableFrom(f.getType())) {
            f.setAccessible(true); View root=(View)f.get(card); if(root!=null) { View v=root.findViewById(id); if(v!=null)return v; }
        }
        return null;
    }
    private static long number(Object row,String method) throws Exception { return ((Number)HostDatabase.call(row,method)).longValue(); }
    private static String time(long time) { return DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())); }
    @Override public void close() {
        closed=true; worker.shutdownNow(); for(var h:handles)h.unhook(); handles.clear();
        main.post(()-> { for(var card:new ArrayList<>(restores.keySet()))restore(card); for(var card:new ArrayList<>(wristVisuals.keySet()))restoreWrist(card); bindings.clear(); });
    }
}
