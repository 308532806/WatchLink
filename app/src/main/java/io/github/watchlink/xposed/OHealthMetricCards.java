package io.github.watchlink.xposed;

import android.content.*;
import android.app.*;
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
final class OHealthMetricCards implements AutoCloseable, Application.ActivityLifecycleCallbacks {
    private final XposedInterface module; private final ClassLoader loader; private final Context app;
    private final SharedPreferences settings; private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<XposedInterface.HookHandle> handles=new CopyOnWriteArrayList<>();
    private final Map<View,Binding> bound=new WeakHashMap<>();
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(16),r->{Thread t=new Thread(r,"WatchLink-metric-cards");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private boolean painting, earlyInstalled; private volatile boolean closed, ready;
    private final Map<Activity,Boolean> homes=new WeakHashMap<>();
    private java.lang.ref.WeakReference<View> pendingOpen=new java.lang.ref.WeakReference<>(null);
    private String nativeWristTitle, nativeHrvTitle;
    private Method hrvPreviewEntries, hrvPreviewMode;
    private record Metric(String account,String title,String value,long timestamp,boolean dateOnly,HrvCardData.Day hrv) {}
    private record Visual(View view,int visibility,CharSequence text,float size){void restore(){view.setVisibility(visibility);if(view instanceof android.widget.TextView t){t.setText(text);t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,size);}}}
    private static final class Click {View.OnClickListener original,installed;boolean clickable;void restore(View v){try{if(clickListener(v)==installed){v.setOnClickListener(original);v.setClickable(clickable);}}catch(Exception ignored){}}}
    private static final class Binding {Object card;final String feature;final List<Visual> original=new ArrayList<>();final Map<View,Click> clicks=new WeakHashMap<>();Metric data;OHealthHrvCardPreview preview;boolean pending,loading,routing;long lastRead,revision;Binding(Object c,String f,View root){card=c;feature=f;snapshot(root,original);}void restore(){if(preview!=null){preview.close();preview=null;}original.forEach(Visual::restore);clicks.forEach((v,c)->c.restore(v));clicks.clear();}}
    private static void snapshot(View view,List<Visual> out){out.add(new Visual(view,view.getVisibility(),view instanceof android.widget.TextView t?t.getText():null,view instanceof android.widget.TextView t?t.getTextSize():0));if(view instanceof android.view.ViewGroup g)for(int i=0;i<g.getChildCount();i++)snapshot(g.getChildAt(i),out);}
    OHealthMetricCards(XposedInterface m,ClassLoader l,Context a,SharedPreferences p,OHealthUiBridge o){module=m;loader=l;app=a;settings=p;owner=o;worker.allowCoreThreadTimeOut(true);}
    private boolean enabled(String key){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,key,false);}
    /** Capture native cards before the async DEX scan can miss their first bind. No reads here. */
    void installEarly()throws Exception {
        if(earlyInstalled||closed)return;earlyInstalled=true;
        int title=app.getResources().getIdentifier("health_wrist_temperature","string",app.getPackageName());
        if(title==0)throw new IllegalStateException("WRIST_CARD_TITLE_MISSING");
        nativeWristTitle=app.getString(title);
        int hrvTitle=app.getResources().getIdentifier("health_hrv_title","string",app.getPackageName());
        nativeHrvTitle=hrvTitle==0?null:app.getString(hrvTitle);
        Class<?> common=Class.forName("com.heytap.health.main.card.common.HealthCommonCardView",false,loader);
        for(Method m:common.getDeclaredMethods())if(m.getReturnType()==void.class&&(Set.of("setDataModel","setDataContent","setDataNotice","setDataNoticeToTime","onAttachedToWindow").contains(m.getName())||Arrays.equals(m.getParameterTypes(),new Class<?>[]{String.class,String.class,String.class})))
            handles.add(HealthSyncHooks.hook(module,m,"healthsync.metric.render."+m.getName()).intercept(chain->{Object result=chain.proceed();if(!painting)observe((View)chain.getThisObject());return result;}));
        ((Application)app).registerActivityLifecycleCallbacks(this);
    }
    void install(Map<String,String> symbols)throws Exception {
        installEarly();
        String preview=symbols.get("HrvPreviewData");
        if(preview!=null){String[] target=preview.split("#");hrvPreviewEntries=Class.forName(target[0],false,loader).getDeclaredMethod(target[1],List.class,List.class);hrvPreviewEntries.setAccessible(true);}
        String mode=symbols.get("HrvPreviewMode");
        if(mode!=null){String[] target=mode.split("#");hrvPreviewMode=Class.forName(target[0],false,loader).getDeclaredMethod(target[1],boolean.class,boolean.class);hrvPreviewMode.setAccessible(true);}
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
                    Binding active = bound.get(owner.commonCard(chain.getThisObject()));
                    open(context,feature,active == null ? null : active.data);return null;
                }return chain.proceed();
            }));
        }
        ready=true;
        main.post(()->{if(closed)return;for(Activity home:new ArrayList<>(homes.keySet()))scan(home.getWindow().getDecorView());for(var e:new ArrayList<>(bound.entrySet()))if(e.getKey().isAttachedToWindow()){route(e.getKey(),e.getValue());if(!e.getValue().loading)load(e.getKey(),e.getValue());}View pending=pendingOpen.get();pendingOpen.clear();Binding b=bound.get(pending);
            if(pending!=null && b!=null && pending.isAttachedToWindow() && enabled(b.feature))open(pending.getContext(),b.feature,b.data);});
    }
    private static Method unique(Class<?> c,Class<?> result,Class<?>...args){var methods=Arrays.stream(c.getDeclaredMethods()).filter(m->m.getReturnType()==result&&Arrays.equals(args,m.getParameterTypes())).toList();if(methods.size()!=1)throw new IllegalStateException("METRIC_CARD_CONTRACT");return methods.get(0);}
    private void ensure(Object card,String feature)throws Exception {View root=owner.commonCard(card);if(root==null||!enabled(feature))return;Binding b=bound.get(root);if(b==null||!b.feature.equals(feature)||b.card!=null&&b.card!=card){if(b!=null)b.restore();b=new Binding(card,feature,root);bound.put(root,b);}else b.card=card;route(root,b);if(ready&&!b.loading&&(b.lastRead==0||SystemClock.elapsedRealtime()-b.lastRead>=30000))load(root,b);else repaint(root);}
    private void observe(View root){
        if(closed)return;
        try{
            Binding b=bound.get(root);
            if(b!=null&&!enabled(b.feature)){bound.remove(root);b.restore();return;}
            if(b==null&&homeContext(root.getContext())&&enabled(HealthSyncConfig.WRIST)&&nativeWristTitle.equals(HostDatabase.call(root,"getTitle"))){b=new Binding(null,HealthSyncConfig.WRIST,root);bound.put(root,b);}
            if(b==null&&homeContext(root.getContext())&&enabled(HealthSyncConfig.HRV)&&nativeHrvTitle!=null&&nativeHrvTitle.equals(HostDatabase.call(root,"getTitle"))){b=new Binding(null,HealthSyncConfig.HRV,root);bound.put(root,b);}
            if(b==null)return;route(root,b);
            if(ready&&!b.loading&&(b.lastRead==0||SystemClock.elapsedRealtime()-b.lastRead>=30000))load(root,b);else repaint(root);
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_BIND_FAILED error="+e.getClass().getSimpleName());}
    }
    private void scan(View v){if(v.getClass().getName().equals("com.heytap.health.main.card.common.HealthCommonCardView")){observe(v);return;}if(v instanceof android.view.ViewGroup g)for(int i=0;i<g.getChildCount();i++)scan(g.getChildAt(i));}
    private static boolean homeContext(Context c){while(c instanceof ContextWrapper w&&!(c instanceof Activity)&&w.getBaseContext()!=c)c=w.getBaseContext();return c instanceof Activity&&c.getClass().getName().equals("com.heytap.health.main.MainActivity");}
    private static View.OnClickListener clickListener(View view)throws Exception {
        Field field=View.class.getDeclaredField("mListenerInfo");field.setAccessible(true);Object info=field.get(view);if(info==null)return null;
        Field click=info.getClass().getDeclaredField("mOnClickListener");click.setAccessible(true);return (View.OnClickListener)click.get(info);
    }
    private void route(View root,Binding b){
        if(b.routing||closed)return;b.routing=true;
        // Native bind resets child listeners after setDataModel/guide. Install after it finishes.
        main.post(()->{b.routing=false;if(closed||bound.get(root)!=b||!enabled(b.feature))return;
            List<View> targets=new ArrayList<>();targets.add(root);
            for(String id:List.of("tv_tip2","iv_icon")){View v=root.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));if(v!=null)targets.add(v);}
            for(View target:targets)try{
                Click state=b.clicks.computeIfAbsent(target,k->new Click());View.OnClickListener current=clickListener(target);
                if(current==state.installed&&state.installed!=null)continue;
                state.original=current;state.clickable=target.isClickable();
                state.installed=v->{if(!enabled(b.feature)){if(state.original!=null)state.original.onClick(v);return;}
                    if(!ready){pendingOpen=new java.lang.ref.WeakReference<>(root);return;}open(v.getContext(),b.feature,b.data);};
                target.setOnClickListener(state.installed);
            }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_ROUTE_FAILED error="+e.getClass().getSimpleName());}
        });
    }
    private void open(Context context,String feature, Metric data){
        try{
            Intent intent=new Intent().setClassName(app.getPackageName(),feature.equals(HealthSyncConfig.HRV)?"com.heytap.health.hrv.hrv.HrvHistoryActivity":OHealthWristPage.ACTIVITY);
            if(data!=null && !data.account().equals(owner.account())) data=null;
            if(feature.equals(HealthSyncConfig.HRV)) {
                intent.putExtra("allDay",true).putExtra("currentDayTime",data==null?System.currentTimeMillis():data.timestamp());
            } else if(data!=null) intent.putExtra(OHealthWristPage.MODE_EXTRA,"体温".equals(data.title())?2:1);
            Context target=context;while(target instanceof ContextWrapper w&&!(target instanceof Activity)&&w.getBaseContext()!=target)target=w.getBaseContext();
            if(!(target instanceof Activity))intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);ProbeLog.info("HEALTH_SYNC_CARD_OPENED kind="+feature);
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_OPEN_FAILED error="+e.getClass().getSimpleName());}
    }
    /** Main-thread invalidation; an in-flight stale read queues one fresh read on completion. */
    void invalidateAndRefresh(){
        if(closed)return;
        for(var entry:new ArrayList<>(bound.entrySet())) {
            View root=entry.getKey();Binding b=entry.getValue();if(root==null)continue;
            b.lastRead=0;b.revision++;
            if(root.isAttachedToWindow()&&!b.loading&&enabled(b.feature))load(root,b);
        }
    }
    private void load(View root,Binding b){if(closed||!ready)return;long revision=b.revision;b.loading=true;b.lastRead=SystemClock.elapsedRealtime();try{worker.execute(()->{try {
        Metric data;
        if(b.feature.equals(HealthSyncConfig.WRIST)){
            var s=owner.loadWrist();
            if(s.body().isEmpty()&&s.points().isEmpty()){main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=null;repaint(root);}});return;}
            boolean skin=!s.points().isEmpty() && (s.body().isEmpty()
                    || s.points().get(s.points().size()-1).time() >= s.body().get(s.body().size()-1).time());
            var list=skin?s.points():s.body();var p=list.get(list.size()-1);
            data=new Metric(s.account(),skin?"皮肤温度":"体温",String.format(Locale.getDefault(),"%.1f℃",p.value()/100.0),p.time(),false,null);
        }else data=loadHrv();
        main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=data;repaint(root);}});
    }catch(Exception e){
            main.post(()->{if(bound.get(root)==b&&b.revision==revision&&!closed){b.data=null;repaint(root);}});
            ProbeLog.info("HEALTH_SYNC_CARD_READ_FAILED kind="+b.feature+" error="+e.getClass().getSimpleName());}finally{main.post(()->{b.loading=false;if(!closed&&bound.get(root)==b&&b.lastRead==0&&root.isAttachedToWindow()&&enabled(b.feature))load(root,b);});}});}catch(RejectedExecutionException ignored){b.loading=false;}}
    private List<HrvCardData.Point> hrvPoints(long start,long end,String uid)throws Exception {
        List<HrvCardData.Point> points=new ArrayList<>();
        for(Object row:owner.read(1073,start,end,uid)){
            String source=(String)HostDatabase.call(row,"getDataClient");
            if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid")))continue;
            points.add(new HrvCardData.Point(((Number)HostDatabase.call(row,"getDataCreatedTimestamp")).longValue(),((Number)HostDatabase.call(row,"getValue")).intValue()));
        }
        return points;
    }
    private Metric loadHrv()throws Exception {
        String uid=owner.account();long now=System.currentTimeMillis();ZoneId zone=ZoneId.systemDefault();
        long recentStart=LocalDate.now(zone).minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var day=HrvCardData.latestDay(hrvPoints(recentStart,now,uid),zone,now);
        if(day==null){
            int date=0,average=0;
            for(Object row:owner.readAllHrv(now-366L*86400000,now,uid)){
                String source=(String)HostDatabase.call(row,"getDataClient");
                if(source==null||!source.matches("WatchLink:[0-9a-f]{64}")||!uid.equals(HostDatabase.call(row,"getSsoid")))continue;
                int d=((Number)HostDatabase.call(row,"getDate")).intValue(),v=((Number)HostDatabase.call(row,"getAvgHrv")).intValue();
                if(d>date&&v>0&&v<=200){date=d;average=v;}
            }
            if(date==0)return null;
            LocalDate selected=LocalDate.parse(Integer.toString(date),DateTimeFormatter.BASIC_ISO_DATE);
            long start=selected.atStartOfDay(zone).toInstant().toEpochMilli(),end=selected.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            day=HrvCardData.latestDay(hrvPoints(start,end-1,uid),zone,now);
            if(day==null)return new Metric(uid,"HRV 日均",average+" ms",start,true,null);
        }
        return new Metric(uid,"HRV 日均",day.average()+" ms",day.latest(),false,day);
    }
    private void repaint(View root){Binding b=bound.get(root);if(b==null)return;if(!enabled(b.feature)){bound.remove(root);b.restore();return;}if(b.data==null){painting=true;try{b.restore();}finally{painting=false;}return;}if(b.pending)return;b.pending=true;main.post(()->{
        b.pending=false;if(bound.get(root)!=b||!root.isAttachedToWindow()||!enabled(b.feature))return;
        try {if(b.data==null)return;if(!b.data.account().equals(owner.account())){bound.remove(root);painting=true;b.restore();return;}painting=true;
            HostDatabase.call(root,"setDataModel",new Class<?>[]{String.class},b.data.title());
            CharSequence content=b.data.value();
            if(b.feature.equals(HealthSyncConfig.WRIST)&&b.data.value().endsWith("℃")){
                android.text.SpannableString temperature=new android.text.SpannableString(content);
                // Match native heart-rate cards: 22sp value, 14sp unit; scale together.
                temperature.setSpan(new android.text.style.RelativeSizeSpan(14f/22f),temperature.length()-1,temperature.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                content=temperature;
            }
            HostDatabase.call(root,"setDataContent",new Class<?>[]{CharSequence.class},content);
            if(b.feature.equals(HealthSyncConfig.WRIST)){
                View value=root.findViewById(app.getResources().getIdentifier("tv_content","id",app.getPackageName()));
                // Native WristTemperatureCard's populated state uses 22sp on this same TextView.
                if(value instanceof android.widget.TextView text)text.setTextSize(22f);
            }
            if(b.data.dateOnly()&&Instant.ofEpochMilli(b.data.timestamp()).atZone(ZoneId.systemDefault()).toLocalDate().equals(LocalDate.now())){
                int today=app.getResources().getIdentifier("lib_base_chart_today","string",app.getPackageName());
                HostDatabase.call(root,"setDataNotice",new Class<?>[]{String.class},today==0?"今天":app.getString(today));
            }else HostDatabase.call(root,"setDataNoticeToTime",new Class<?>[]{long.class},b.data.timestamp());
            owner.clearWristExtras(root);
            if(b.feature.equals(HealthSyncConfig.HRV)&&b.data.hrv()!=null&&hrvPreviewEntries!=null&&hrvPreviewMode!=null){
                if(b.preview==null)b.preview=new OHealthHrvCardPreview(root,loader,hrvPreviewEntries,hrvPreviewMode);
                b.preview.render(b.data.hrv());
            }else if(b.preview!=null){b.preview.close();b.preview=null;}
        }catch(Exception e){ProbeLog.info("HEALTH_SYNC_CARD_PAINT_FAILED error="+e.getClass().getSimpleName());}finally{painting=false;}
    });}
    @Override public void onActivityResumed(Activity activity){if(activity.getClass().getName().equals("com.heytap.health.main.MainActivity")){homes.put(activity,true);main.post(()->{if(!closed&&!activity.isDestroyed())scan(activity.getWindow().getDecorView());});}}
    @Override public void onActivityDestroyed(Activity activity){
        homes.remove(activity);
        for(var entry:new ArrayList<>(bound.entrySet())){
            Context context=entry.getKey().getContext();while(context instanceof ContextWrapper wrapper&&!(context instanceof Activity)&&wrapper.getBaseContext()!=context)context=wrapper.getBaseContext();
            if(context==activity){bound.remove(entry.getKey());entry.getValue().restore();}
        }
    }
    @Override public void onActivityCreated(Activity a,Bundle b){} @Override public void onActivityStarted(Activity a){} @Override public void onActivityPaused(Activity a){} @Override public void onActivityStopped(Activity a){} @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    @Override public void close(){closed=true;ready=false;worker.shutdownNow();for(var h:handles)h.unhook();handles.clear();((Application)app).unregisterActivityLifecycleCallbacks(this);main.removeCallbacksAndMessages(null);main.post(()->{bound.values().forEach(Binding::restore);bound.clear();homes.clear();pendingOpen.clear();});}
}
