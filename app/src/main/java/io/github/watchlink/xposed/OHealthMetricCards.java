package io.github.watchlink.xposed;

import android.content.*;
import android.os.*;
import android.view.View;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.*;
import java.lang.reflect.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Repaints imported metrics after native async empty-state updates, scoped to a bound card. */
@RequiresApi(34)
final class OHealthMetricCards implements AutoCloseable {
    private final XposedInterface module; private final ClassLoader loader; private final Context app;
    private final SharedPreferences settings; private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<XposedInterface.HookHandle> handles=new CopyOnWriteArrayList<>();
    private final Map<View,Binding> bound=new WeakHashMap<>();
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(16),r->{Thread t=new Thread(r,"WatchLink-metric-cards");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private boolean painting; private volatile boolean closed;
    private record Metric(String account,String title,String value,String notice) {}
    private record Visual(View view,int visibility,CharSequence text){void restore(){view.setVisibility(visibility);if(view instanceof android.widget.TextView t)t.setText(text);}}
    private static final class Binding {final Object card;final String feature;final List<Visual> original=new ArrayList<>();Metric data;boolean pending,loading;long lastRead,revision;Binding(Object c,String f,View root){card=c;feature=f;snapshot(root,original);}void restore(){original.forEach(Visual::restore);}}
    private static void snapshot(View view,List<Visual> out){out.add(new Visual(view,view.getVisibility(),view instanceof android.widget.TextView t?t.getText():null));if(view instanceof android.view.ViewGroup g)for(int i=0;i<g.getChildCount();i++)snapshot(g.getChildAt(i),out);}
    OHealthMetricCards(XposedInterface m,ClassLoader l,Context a,SharedPreferences p,OHealthUiBridge o){module=m;loader=l;app=a;settings=p;owner=o;worker.allowCoreThreadTimeOut(true);}
    private boolean enabled(String key){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,key,false);}
    void install(Map<String,String> symbols)throws Exception {
        Class<?> common=Class.forName("com.heytap.health.main.card.common.HealthCommonCardView",false,loader);
        for(Method m:common.getDeclaredMethods())if(m.getReturnType()==void.class&&(Set.of("setDataModel","setDataContent","setDataNotice","onAttachedToWindow").contains(m.getName())||Arrays.equals(m.getParameterTypes(),new Class<?>[]{String.class,String.class,String.class})))
            handles.add(HealthSyncHooks.hook(module,m,"healthsync.metric.render."+m.getName()).intercept(chain->{Object result=chain.proceed();if(!painting)repaint((View)chain.getThisObject());return result;}));
        Set<Method> recycleHooks=new HashSet<>();
        for(String key:List.of("WristTemperatureCard","HRVCard")) {
            String name=symbols.get(key);if(name==null){ProbeLog.info("HEALTH_SYNC_CARD_UNAVAILABLE kind="+key);continue;}
            Class<?> type=Class.forName(name,false,loader);String feature=key.equals("HRVCard")?HealthSyncConfig.HRV:HealthSyncConfig.WRIST;
            // Native refresh callbacks also run for an existing card after hot reload or a
            // tab switch, when RecyclerView does not perform another bind.
            for(Method refresh:type.getDeclaredMethods())if(refresh.getReturnType()==void.class&&refresh.getParameterCount()==0&&!Modifier.isStatic(refresh.getModifiers()))
                handles.add(HealthSyncHooks.hook(module,refresh,"healthsync.metric.refresh."+key+"."+refresh.getName()).intercept(chain->{Object result=chain.proceed();ensure(chain.getThisObject(),feature);return result;}));
            Class<?>[] bindArgs={Class.forName("androidx.recyclerview.widget.RecyclerView$ViewHolder",false,loader),int.class,Context.class};
            Method bind=unique(type,void.class,bindArgs),click=unique(type,void.class,Context.class);
            Method base=type.getSuperclass().getDeclaredMethod(bind.getName(),bindArgs);
            if(recycleHooks.add(base))handles.add(HealthSyncHooks.hook(module,base,"healthsync.metric.recycle").intercept(chain->{View root=owner.commonCard(chain.getThisObject());if(root!=null){Binding old=bound.remove(root);if(old!=null){painting=true;try{old.restore();}finally{painting=false;}}}return chain.proceed();}));
            handles.add(HealthSyncHooks.hook(module,bind,"healthsync.metric.bind."+key).intercept(chain->{
                Object result=chain.proceed();Object card=chain.getThisObject();View root=owner.commonCard(card);
                if(root!=null&&enabled(feature))ensure(card,feature);return result;
            }));
            handles.add(HealthSyncHooks.hook(module,click,"healthsync.metric.open."+key).intercept(chain->{
                if(enabled(feature)&&chain.getArg(0) instanceof Context context){
                    Intent intent=new Intent().setClassName(app.getPackageName(),feature.equals(HealthSyncConfig.HRV)?"com.heytap.health.hrv.hrv.HrvHistoryActivity":OHealthWristPage.ACTIVITY);
                    if(feature.equals(HealthSyncConfig.HRV))intent.putExtra("allDay",true).putExtra("currentDayTime",System.currentTimeMillis());
                    context.startActivity(intent);return null;
                }return chain.proceed();
            }));
        }
    }
    private static Method unique(Class<?> c,Class<?> result,Class<?>...args){var methods=Arrays.stream(c.getDeclaredMethods()).filter(m->m.getReturnType()==result&&Arrays.equals(args,m.getParameterTypes())).toList();if(methods.size()!=1)throw new IllegalStateException("METRIC_CARD_CONTRACT");return methods.get(0);}
    private void ensure(Object card,String feature)throws Exception {View root=owner.commonCard(card);if(root==null||!enabled(feature))return;Binding b=bound.get(root);if(b==null||b.card!=card){b=new Binding(card,feature,root);bound.put(root,b);}if(!b.loading&&(b.lastRead==0||SystemClock.elapsedRealtime()-b.lastRead>=30000))load(root,b);else repaint(root);}
    /** Main-thread invalidation; an in-flight stale read queues one fresh read on completion. */
    void invalidateAndRefresh(){
        if(closed)return;
        for(var entry:new ArrayList<>(bound.entrySet())) {
            View root=entry.getKey();Binding b=entry.getValue();if(root==null)continue;
            b.lastRead=0;b.revision++;
            if(root.isAttachedToWindow()&&!b.loading&&enabled(b.feature))load(root,b);
        }
    }
    private void load(View root,Binding b){if(closed)return;long revision=b.revision;b.loading=true;b.lastRead=SystemClock.elapsedRealtime();worker.execute(()->{try {
        Metric data;
        if(b.feature.equals(HealthSyncConfig.WRIST)){
            var s=owner.loadWrist();boolean night=owner.hasNightWrist();
            if(s.body().isEmpty()&&(s.points().isEmpty()||night)){main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=null;repaint(root);}});return;}
            boolean skin=!night&&!s.points().isEmpty();var list=skin?s.points():s.body();var p=list.get(list.size()-1);
            String notice=DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(p.time()).atZone(ZoneId.systemDefault()))+(skin?" · 单次测量":" · 华为分析");
            if(skin&&!s.body().isEmpty()){var core=s.body().get(s.body().size()-1);notice=String.format(Locale.getDefault(),"体温 %.2f℃ · ",core.value()/100.0)+DateTimeFormatter.ofPattern("MM-dd").format(Instant.ofEpochMilli(core.time()).atZone(ZoneId.systemDefault()));}
            data=new Metric(s.account(),skin?(s.body().isEmpty()?"皮肤温度":"皮肤温度/体温"):"体温 · 华为分析",String.format(Locale.getDefault(),"%.2f ℃",p.value()/100.0),notice);
        }else{
            String uid=owner.account();long until=System.currentTimeMillis(),today=LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();long sum=0,count=0,latest=0,lastValue=0;
            for(Object r:owner.read(1073,until-2L*86400000,until,uid)){
                String source=(String)HostDatabase.call(r,"getDataClient");if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(r,"getSsoid")))continue;
                long time=((Number)HostDatabase.call(r,"getDataCreatedTimestamp")).longValue(),v=((Number)HostDatabase.call(r,"getValue")).longValue();if(v<=0||v>200)continue;
                if(time>=today){sum+=v;count++;}if(time>latest){latest=time;lastValue=v;}
            }
            if(latest==0){int date=0,average=0;for(Object row:owner.readAllHrv(until-366L*86400000,until,uid)){
                String source=(String)HostDatabase.call(row,"getDataClient");if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid")))continue;
                int day=((Number)HostDatabase.call(row,"getDate")).intValue(),v=((Number)HostDatabase.call(row,"getAvgHrv")).intValue();if(day>date&&v>0&&v<=200){date=day;average=v;}
            }if(date==0){main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=null;repaint(root);}});return;}
            LocalDate day=LocalDate.parse(Integer.toString(date),DateTimeFormatter.BASIC_ISO_DATE);long start=day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            for(Object row:owner.read(1073,start,day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()-1,uid)){
                String source=(String)HostDatabase.call(row,"getDataClient");if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid")))continue;
                long time=((Number)HostDatabase.call(row,"getDataCreatedTimestamp")).longValue(),v=((Number)HostDatabase.call(row,"getValue")).longValue();if(time>latest&&v>0&&v<=200){latest=time;lastValue=v;}
            }
            if(latest==0){Metric summary=new Metric(uid,"HRV",average+" ms",day.format(DateTimeFormatter.ofPattern("MM-dd"))+" · 当日平均");main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=summary;repaint(root);}});return;}
            }data=new Metric(uid,"HRV",(count>0?Math.round(sum/(double)count):lastValue)+" ms",count>0?"今日平均 · 华为同步":DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(latest).atZone(ZoneId.systemDefault()))+" · 最新测量");
        }
        main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=data;repaint(root);}});
    }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_READ_FAILED kind="+b.feature+" error="+e.getClass().getSimpleName());}finally{main.post(()->{b.loading=false;if(!closed&&bound.get(root)==b&&b.lastRead==0&&root.isAttachedToWindow()&&enabled(b.feature))load(root,b);});}});}
    private void repaint(View root){Binding b=bound.get(root);if(b==null)return;if(!enabled(b.feature)){bound.remove(root);b.restore();return;}if(b.data==null){painting=true;try{b.restore();}finally{painting=false;}return;}if(b.pending)return;b.pending=true;main.post(()->{
        b.pending=false;if(bound.get(root)!=b||!root.isAttachedToWindow()||!enabled(b.feature))return;
        try {if(b.data==null)return;if(!b.data.account().equals(owner.account())){bound.remove(root);painting=true;b.restore();return;}painting=true;
            HostDatabase.call(root,"setDataModel",new Class<?>[]{String.class},b.data.title());
            HostDatabase.call(root,"setDataContent",new Class<?>[]{CharSequence.class},b.data.value());
            HostDatabase.call(root,"setDataNotice",new Class<?>[]{String.class},b.data.notice());owner.clearWristExtras(root);
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_PAINT_FAILED error="+e.getClass().getSimpleName());}finally{painting=false;}
    });}
    @Override public void close(){closed=true;worker.shutdownNow();for(var h:handles)h.unhook();handles.clear();main.post(()->{bound.values().forEach(Binding::restore);bound.clear();});}
}
