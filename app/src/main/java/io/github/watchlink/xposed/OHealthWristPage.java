package io.github.watchlink.xposed;

import androidx.annotation.RequiresApi;
import android.app.Activity;
import android.app.Application;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.HealthSyncConfig;
import io.github.watchlink.healthsync.HostDatabase;
import java.lang.reflect.Proxy;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Absolute-temperature mode inside OHealth 6111100's own history Activity, toolbar and tabs.
 * Native 1063 readings remain unchanged; no synthetic 1064 baseline/confidence is persisted. */
@RequiresApi(34)
final class OHealthWristPage implements AutoCloseable, Application.ActivityLifecycleCallbacks {
    static final String ACTIVITY="com.heytap.health.wrist_temperature.ui.WristTemperatureHistoryActivity";
    static final String EXTRA="io.github.watchlink.ABSOLUTE_SKIN_TEMPERATURE";
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Application app;
    private final SharedPreferences settings;
    private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"WatchLink-wrist-page");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Map<Activity,Page> pages=new HashMap<>();
    private final List<XposedInterface.HookHandle> handles=new ArrayList<>();
    private volatile boolean closed;
    OHealthWristPage(XposedInterface module,ClassLoader loader,Context app,SharedPreferences settings,OHealthUiBridge owner) {
        this.module=module;this.loader=loader;this.app=(Application)app;this.settings=settings;this.owner=owner;worker.allowCoreThreadTimeOut(true);
    }
    private boolean enabled(){return !closed&&settings.getBoolean(HealthSyncConfig.ENABLED,false)&&settings.getBoolean(HealthSyncConfig.WRIST,false);}
    void install() throws Exception {
        Class<?> activity=Class.forName(ACTIVITY,false,loader);
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreate",Bundle.class),"healthsync.wrist.page").intercept(chain->{
            Object result=chain.proceed();Activity target=(Activity)chain.getThisObject();
            if(!closed&&enabled()&&target.getIntent().getBooleanExtra(EXTRA,false)) {
                try {Page page=new Page(target,(Bundle)chain.getArg(0));pages.put(target,page);page.load();}
                catch(Exception e){ProbeLog.info("HEALTH_SYNC_WRIST_PAGE_FAILED error="+e.getClass().getSimpleName());target.finish();}
            }
            return result;
        }));
        // The stock explanation menu describes nightly deviations, which does not apply to spot measurements.
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreateOptionsMenu",android.view.Menu.class),"healthsync.wrist.page.menu").intercept(chain->{
            if(pages.containsKey((Activity)chain.getThisObject()))return false;
            return chain.proceed();
        }));
        app.registerActivityLifecycleCallbacks(this);
    }
    private Object call(Object target,String method,Class<?>[] signature,Object...args)throws Exception{return HostDatabase.call(target,method,signature,args);}
    private View find(Activity a,String id){return a.findViewById(a.getResources().getIdentifier(id,"id",a.getPackageName()));}
    private final class Page {
        final Activity activity;final LinearLayout body;final TextView date,value,notice,list;final View chart;
        LocalDate anchor=LocalDate.now();int mode;long generation;boolean initial=true;
        Page(Activity a,Bundle state)throws Exception {
            activity=a;
            if(state!=null&&state.containsKey(EXTRA+".date")){anchor=LocalDate.ofEpochDay(state.getLong(EXTRA+".date"));mode=state.getInt(EXTRA+".mode",0);initial=false;}
            View pager=find(a,"vp_health_wrist_temperature_history");View tabs=find(a,"segment_wrist_temperature_history");
            if(pager==null||tabs==null||!(pager.getParent() instanceof ViewGroup))throw new IllegalStateException("WRIST_PAGE_LAYOUT");
            View dateBar=find(a,"fl_wrist_t_date_bar");if(dateBar!=null)dateBar.setVisibility(View.GONE);
            ViewGroup parent=(ViewGroup)pager.getParent();int index=parent.indexOfChild(pager);ViewGroup.LayoutParams lp=pager.getLayoutParams();
            ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);
            body=new LinearLayout(a);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(16),dp(20),dp(32));scroll.addView(body);
            parent.removeView(pager);parent.addView(scroll,index,lp);
            // OHealth's inset handler owns ScrollView padding and uses the expanded app bar.
            // Compensate its collapsed offset visually; changing padding here fights that handler
            // and requests another layout on every frame. Preserve ordinary user scrolling.
            scroll.setClipToPadding(false);
            scroll.getViewTreeObserver().addOnPreDrawListener(()->{
                if(!closed){int[] tabPosition=new int[2],bodyPosition=new int[2];tabs.getLocationOnScreen(tabPosition);body.getLocationOnScreen(bodyPosition);
                    float offset=body.getTranslationY()+tabPosition[1]+tabs.getHeight()-bodyPosition[1]-scroll.getScrollY();
                    if(Math.abs(body.getTranslationY()-offset)>0.5f)body.setTranslationY(offset);}
                return true;
            });
            for(String id:List.of("lib_base_toolbar","lib_base_collapsing_toolbar_layout")){View titleView=find(a,id);if(titleView!=null)call(titleView,"setTitle",new Class<?>[]{CharSequence.class},"皮肤温度");}
            call(tabs,"setSegmentButtons",new Class<?>[]{String[].class},(Object)new String[]{"日","周","月","年"});
            LinearLayout nav=new LinearLayout(a);nav.setGravity(Gravity.CENTER_VERTICAL);
            TextView previous=label("‹",30),next=label("›",30);date=label("",17);date.setGravity(Gravity.CENTER);
            previous.setContentDescription("上一时段");next.setContentDescription("下一时段");
            nav.addView(previous,new LinearLayout.LayoutParams(dp(48),dp(48)));nav.addView(date,new LinearLayout.LayoutParams(0,dp(48),1));nav.addView(next,new LinearLayout.LayoutParams(dp(48),dp(48)));body.addView(nav);
            previous.setOnClickListener(v->move(-1));next.setOnClickListener(v->move(1));
            date.setOnClickListener(v->new DatePickerDialog(a,(picker,y,m,d)->{anchor=LocalDate.of(y,m+1,d);initial=false;load();},anchor.getYear(),anchor.getMonthValue()-1,anchor.getDayOfMonth()).show());
            TextView title=label("皮肤温度 · 单次测量",16);body.addView(title);value=label("读取中…",34);body.addView(value);notice=label("",14);body.addView(notice);
            chart=(View)Class.forName("com.heytap.health.wrist_temperature.view.WristTemperatureChart",false,loader).getConstructor(Context.class).newInstance(a);
            // The stock wrist renderer shades deviations against a baseline. Use the host's standard
            // chart renderer for absolute spot readings, retaining its native axes and chart View.
            call(chart,"setIfDrawMask",new Class<?>[]{boolean.class},false);
            Class<?> rendererType=Class.forName("com.github.mikephil.charting.renderer.CombinedChartRenderer",false,loader);
            Object renderer=rendererType.getConstructor(Class.forName("com.github.mikephil.charting.charts.CombinedChart",false,loader),Class.forName("com.github.mikephil.charting.animation.ChartAnimator",false,loader),Class.forName("com.github.mikephil.charting.utils.ViewPortHandler",false,loader)).newInstance(chart,HostDatabase.call(chart,"getAnimator"),HostDatabase.call(chart,"getViewPortHandler"));
            call(chart,"setRenderer",new Class<?>[]{Class.forName("com.github.mikephil.charting.renderer.DataRenderer",false,loader)},renderer);
            body.addView(chart,new LinearLayout.LayoutParams(-1,dp(265)));
            body.addView(label("测量记录",19));list=label("",16);list.setTextIsSelectable(true);body.addView(list);
            body.addView(label("来源：华为运动健康。显示实际皮肤温度；尚无可用夜间基线。",13));
            Class<?> listener=Class.forName("com.coui.appcompat.segmentbutton.COUISegmentButtonLayout$OnSelectedSegmentChangeListener",false,loader);
            Object callback=Proxy.newProxyInstance(loader,new Class<?>[]{listener},(p,m,args)->{
                if(m.getName().equals("onSelectedSegmentChange")){int selected=(Integer)args[1];if(selected!=mode){mode=selected;initial=false;load();}return null;}
                if(m.getName().equals("toString"))return "WatchLink wrist period";
                if(m.getName().equals("hashCode"))return System.identityHashCode(p);
                if(m.getName().equals("equals"))return p==args[0];return null;
            });
            // HealthSegmentButtonLayout binds its ViewPager on first layout; install after that binding.
            tabs.post(()->{try{call(tabs,"setOnSelectedSegmentChangeListener",new Class<?>[]{listener},callback);call(tabs,"selectSegmentAt",new Class<?>[]{int.class},mode);}catch(Exception e){a.finish();}});
        }
        int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
        TextView label(String s,int size){TextView v=new TextView(activity);v.setText(s);v.setTextSize(size);v.setPadding(0,dp(6),0,dp(6));v.setTextColor((activity.getResources().getConfiguration().uiMode&48)==32?Color.WHITE:Color.rgb(35,35,35));return v;}
        void move(int direction){anchor=switch(mode){case 1->anchor.plusWeeks(direction);case 2->anchor.plusMonths(direction);case 3->anchor.plusYears(direction);default->anchor.plusDays(direction);};initial=false;load();}
        LocalDate start(){return switch(mode){case 1->anchor.minusDays(anchor.getDayOfWeek().getValue()-1);case 2->anchor.withDayOfMonth(1);case 3->anchor.withDayOfYear(1);default->anchor;};}
        LocalDate end(LocalDate start){return switch(mode){case 1->start.plusWeeks(1);case 2->start.plusMonths(1);case 3->start.plusYears(1);default->start.plusDays(1);};}
        void load(){
            long token=++generation;
            if(closed||activity.isFinishing())return;
            worker.execute(()->{
                try {var snapshot=owner.loadWrist();main.post(()->{
                    if(closed||generation!=token||activity.isFinishing()||!pages.containsKey(activity))return;
                    try {
                        if(!enabled()||!snapshot.account().equals(owner.account())){list.setText("");value.setText("暂无可显示数据");call(chart,"clear",new Class<?>[0]);return;}
                        if(initial&&!snapshot.points().isEmpty()){anchor=Instant.ofEpochMilli(snapshot.points().get(snapshot.points().size()-1).time()).atZone(ZoneId.systemDefault()).toLocalDate();initial=false;}
                        render(snapshot.points());
                    }catch(Exception e){value.setText("暂时无法显示");ProbeLog.info("HEALTH_SYNC_WRIST_PAGE_RENDER_FAILED error="+e.getClass().getSimpleName()+" at="+(e.getStackTrace().length>0?e.getStackTrace()[0]:"unknown"));}
                });}catch(Exception e){main.post(()->{if(!closed&&generation==token)value.setText("暂时无法读取");});}
            });
        }
        void render(List<OHealthUiBridge.WristPoint> all)throws Exception {
            LocalDate first=start(),last=end(first);ZoneId zone=ZoneId.systemDefault();long from=first.atStartOfDay(zone).toInstant().toEpochMilli(),until=last.atStartOfDay(zone).toInstant().toEpochMilli();
            date.setText(mode==0?first.toString():first+" — "+last.minusDays(1));
            var points=all.stream().filter(p->p.time()>=from&&p.time()<until).toList();
            value.setText(points.isEmpty()?"暂无测量":String.format(Locale.getDefault(),"%.2f ℃",points.get(points.size()-1).value()/100.0));
            notice.setText(points.isEmpty()?"此时段没有皮肤温度记录":"最新测量 · "+DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").format(Instant.ofEpochMilli(points.get(points.size()-1).time()).atZone(zone))+" · 共 "+points.size()+" 次");
            StringBuilder text=new StringBuilder();for(int i=points.size()-1;i>=Math.max(0,points.size()-200);i--){var p=points.get(i);text.append(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").format(Instant.ofEpochMilli(p.time()).atZone(zone))).append("     ").append(String.format(Locale.getDefault(),"%.2f ℃",p.value()/100.0)).append('\n');}
            if(points.size()>200)text.append("列表显示最近 200 次；图表包含此时段全部测量。");list.setText(text);
            Class<?> unitType=Class.forName("com.heytap.health.core.widget.charts.data.TimeUnit",false,loader);Object seconds=unitType.getField("SECOND").get(null);
            call(chart,"setXAxisTimeUnit",new Class<?>[]{unitType},seconds);call(chart,"setXStart",new Class<?>[]{double.class},from/1000.0);
            call(chart,"setTimeXAxisMinimum",new Class<?>[]{long.class},from);call(chart,"setTimeXAxisMaximum",new Class<?>[]{long.class},until);
            call(chart,"setDrawZeroGridLine",new Class<?>[]{boolean.class},false);
            Class<?> formatter=Class.forName("np.a",false,loader);
            for(boolean x:new boolean[]{true,false}) {
                Object format=Proxy.newProxyInstance(loader,new Class<?>[]{formatter},(p,m,args)->{
                    if(!m.getName().equals("g"))return m.getName().equals("toString")?"WatchLink temperature axis":null;
                    double d=(Double)args[0];return x?(mode==0&&d>=until/1000.0?"24:00":DateTimeFormatter.ofPattern(mode==0?"HH:mm":"MM-dd").format(Instant.ofEpochMilli((long)(d*1000)).atZone(zone))):String.format(Locale.getDefault(),"%.1f",d);
                });call(chart,x?"setXAxisValueFormatter":"setYAxisValueFormatter",new Class<?>[]{formatter},format);
            }
            float min=points.isEmpty()?30:points.stream().mapToInt(OHealthUiBridge.WristPoint::value).min().orElse(3000)/100f;
            float max=points.isEmpty()?38:points.stream().mapToInt(OHealthUiBridge.WristPoint::value).max().orElse(3800)/100f;
            float low=(float)Math.floor(min-0.5),high=(float)Math.ceil(max+0.5);Object axis=HostDatabase.call(chart,"getAxisRight");
            call(axis,"setAxisMinimum",new Class<?>[]{float.class},low);call(axis,"setAxisMaximum",new Class<?>[]{float.class},high);call(axis,"setGranularity",new Class<?>[]{float.class},0.5f);
            call(chart,"setYAxisRightValues",new Class<?>[]{float[].class},new float[]{low,(low+high)/2,high});
            Class<?> pointType=Class.forName("com.heytap.health.core.widget.charts.data.TimeStampedData",false,loader);List<Object> nativePoints=new ArrayList<>();
            for(var p:points)nativePoints.add(pointType.getConstructor(long.class,float.class).newInstance(p.time(),p.value()/100f));
            call(chart,"setEntryData",new Class<?>[]{List.class},nativePoints);
            Object data=HostDatabase.call(chart,"getData"),lineData=HostDatabase.call(data,"getLineData"),set=call(lineData,"getDataSetByIndex",new Class<?>[]{int.class},0);
            call(set,"setDrawCircles",new Class<?>[]{boolean.class},true);call(set,"setCircleRadius",new Class<?>[]{float.class},4f);call(set,"setCircleColor",new Class<?>[]{int.class},Color.rgb(54,126,210));
            call(set,"setColor",new Class<?>[]{int.class},Color.TRANSPARENT); // Preserve gaps; each point is an actual spot measurement.
            call(chart,"notifyDataSetChanged",new Class<?>[0]);chart.invalidate();
            ProbeLog.info("HEALTH_SYNC_WRIST_PAGE_VISIBLE mode="+mode+" points="+points.size());
        }
    }
    @Override public void onActivityDestroyed(Activity a){Page p=pages.remove(a);if(p!=null)p.generation++;}
    @Override public void onActivityResumed(Activity a){Page p=pages.get(a);if(p!=null)p.load();}
    @Override public void onActivityCreated(Activity a,Bundle b){}
    @Override public void onActivityStarted(Activity a){}
    @Override public void onActivityPaused(Activity a){}
    @Override public void onActivityStopped(Activity a){}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b){Page p=pages.get(a);if(p!=null){b.putLong(EXTRA+".date",p.anchor.toEpochDay());b.putInt(EXTRA+".mode",p.mode);}}
    @Override public void close(){closed=true;worker.shutdownNow();handles.forEach(XposedInterface.HookHandle::unhook);app.unregisterActivityLifecycleCallbacks(this);main.post(()->{for(Activity a:List.copyOf(pages.keySet()))a.finish();pages.clear();});}
}
