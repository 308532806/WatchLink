package io.github.watchlink.xposed;

import android.app.*;
import android.content.*;
import android.graphics.Color;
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

/** Adapts the host's original four Fragments and chart instances. No replacement layout,
 * persisted synthetic baseline, or measurement interpolation is used for spot readings. */
@RequiresApi(34)
final class OHealthWristPage implements AutoCloseable,Application.ActivityLifecycleCallbacks {
    static final String ACTIVITY="com.heytap.health.wrist_temperature.ui.WristTemperatureHistoryActivity";
    private static final String UI="com.heytap.health.wrist_temperature.ui.";
    private static final String CHART="com.heytap.health.wrist_temperature.view.WristTemperatureChart";
    private static final String MODE_EXTRA="io.github.watchlink.TEMPERATURE_MODE";
    private final Map<Activity,Boolean> nightAvailable=new WeakHashMap<>();
    private final int bodyMenuId=View.generateViewId();
    private final XposedInterface module;private final ClassLoader loader;private final Application app;
    private final SharedPreferences settings;private final OHealthUiBridge owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"WatchLink-native-wrist");t.setDaemon(true);return t;},new ThreadPoolExecutor.DiscardOldestPolicy());
    private final List<XposedInterface.HookHandle> handles=new CopyOnWriteArrayList<>();
    private final Map<Activity,OHealthUiBridge.WristSnapshot> pages=new WeakHashMap<>();
    private final Map<Activity,OHealthUiBridge.WristSnapshot> available=new WeakHashMap<>();
    private final Map<Object,Fragment> fragments=new WeakHashMap<>();private final Map<Object,Object> models=new WeakHashMap<>();
    private final Map<View,Range> charts=new WeakHashMap<>();private final Set<View> queued=Collections.newSetFromMap(new WeakHashMap<>());
    private boolean painting;private volatile boolean closed;
    private static final class Range {long from,until;NativeChart original;}
    private record NativeChart(Object renderer,Object xFormat,Object yFormat,Object unit,double start,float xMin,float xMax,float yMin,float yMax,Object data){}
    private static final class Fragment {final Object target;final Activity activity;final View root;final boolean day;long from,until;Fragment(Object t,Activity a,View v,boolean d){target=t;activity=a;root=v;day=d;}}
    OHealthWristPage(XposedInterface m,ClassLoader l,Context a,SharedPreferences s,OHealthUiBridge o){module=m;loader=l;app=(Application)a;settings=s;owner=o;worker.allowCoreThreadTimeOut(true);}
    private boolean enabled(){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.WRIST,false);}
    private boolean absolute(Activity a){try{var data=pages.get(a);return enabled()&&data!=null&&data.account().equals(owner.account());}catch(Exception e){return false;}}
    private boolean body(Activity a){return a.getIntent().getIntExtra(MODE_EXTRA,1)==2;}
    private Activity activity(Context c){while(c instanceof ContextWrapper w){if(c instanceof Activity a)return a;c=w.getBaseContext();}return c instanceof Activity a?a:null;}
    void install(Map<String,String> symbols)throws Exception {
        installNightRows(symbols);
        Class<?> activity=Class.forName(ACTIVITY,false,loader),vm=Class.forName("com.heytap.health.wrist_temperature.viewmodel.WristHistoryViewModel",false,loader);
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreate",Bundle.class),"healthsync.wrist.native.open").intercept(chain->{Object result=chain.proceed();load((Activity)chain.getThisObject());return result;}));
        Class<?> function=Class.forName("kotlin.jvm.functions.Function1",false,loader);
        Method bounds=unique(vm,void.class,function);
        handles.add(HealthSyncHooks.hook(module,bounds,"healthsync.wrist.native.bounds").intercept(chain->{
            Fragment f=fragments.get(models.get(chain.getThisObject()));
            if(f==null||!absolute(f.activity))return chain.proceed();
            var points=pages.get(f.activity).points();Object callback=chain.getArg(0);
            Object pair=Class.forName("kotlin.Pair",false,loader).getConstructor(Object.class,Object.class).newInstance(points.get(0).time(),points.get(points.size()-1).time());
            main.post(()->{try{if(absolute(f.activity)&&f.root.isAttachedToWindow())call(callback,"invoke",new Class<?>[]{Object.class},pair);}catch(Exception e){failure("BOUNDS",e);}});return null;
        }));
        for(String name:List.of("WristTemperatureHistoryDayFragment","WristTemperatureHistoryBaseFragment","WristTemperatureHistoryWeekFragment","WristTemperatureHistoryMonthFragment","WristTemperatureHistoryYearFragment")) {
            Class<?> type=Class.forName(UI+name,false,loader);boolean day=name.endsWith("DayFragment");
            try{handles.add(HealthSyncHooks.hook(module,type.getDeclaredMethod("initView",View.class),"healthsync.wrist.native.fragment."+name).intercept(chain->{Object result=chain.proceed();Object target=chain.getThisObject();Activity a=(Activity)call(target,"getActivity");if(a!=null&&ACTIVITY.equals(a.getClass().getName())){
                // Family pages keep their own account and native interpretation.
                if(call(a,"getFamilyConfig")!=null)return result;
                Fragment f=new Fragment(target,a,(View)chain.getArg(0),day);fragments.put(target,f);
                for(Class<?> c=target.getClass();c!=null;c=c.getSuperclass())for(Field field:c.getDeclaredFields())if(field.getType()==vm){field.setAccessible(true);Object value=field.get(target);if(value!=null)models.put(value,target);}
            }return result;}));}catch(NoSuchMethodException inherited){}
            for(Method method:type.getDeclaredMethods())if(!Modifier.isAbstract(method.getModifiers())&&method.getReturnType()==void.class&&(day&&Arrays.equals(method.getParameterTypes(),new Class<?>[]{long.class})||!day&&Arrays.equals(method.getParameterTypes(),new Class<?>[]{long.class,long.class})))
                handles.add(HealthSyncHooks.hook(module,method,"healthsync.wrist.native.period."+name+"."+method.getName()).intercept(chain->{Object result=chain.proceed();Fragment f=fragments.get(chain.getThisObject());if(f!=null&&absolute(f.activity)){
                    long from=(Long)chain.getArg(0);if(from>0){f.from=day?startDay(from):from;f.until=day?nextDay(from):(Long)chain.getArg(1);queue(f);}
                }return result;}));
        }
        Class<?> chart=Class.forName(CHART,false,loader);
        // The stock temperature setters cast to the proprietary delta renderer. The manual
        // mode uses the host's ordinary CombinedChartRenderer on the same chart instance.
        for(String method:List.of("setIfDrawMask","setChartType","setMaskColor"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,method.equals("setIfDrawMask")?boolean.class:int.class),"healthsync.wrist.native.delta."+method).intercept(chain->{View v=(View)chain.getThisObject();Range state=charts.get(v);if(closed&&state!=null&&state.original!=null)restoreChart(v,state);return absolute(activity(v.getContext()))?null:chain.proceed();}));
        for(String method:List.of("setTimeXAxisMinimum","setTimeXAxisMaximum"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,long.class),"healthsync.wrist.native."+method).intercept(chain->{Object result=chain.proceed();if(!painting){View v=(View)chain.getThisObject();Range r=charts.computeIfAbsent(v,k->new Range());if(method.endsWith("Minimum"))r.from=(Long)chain.getArg(0);else r.until=(Long)chain.getArg(0);}return result;}));
        for(String method:List.of("setEntryData","setEntryDataYeat"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,List.class),"healthsync.wrist.native."+method).intercept(chain->{Object result=chain.proceed();if(!painting){View v=(View)chain.getThisObject();Activity a=activity(v.getContext());if(absolute(a))queueChart(v);}return result;}));
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreateOptionsMenu",Menu.class),"healthsync.wrist.native.menu").intercept(chain->{
            Activity a=(Activity)chain.getThisObject();Object result=absolute(a)?false:chain.proceed();Menu menu=(Menu)chain.getArg(0);menu.removeItem(bodyMenuId);
            var data=available.get(a);if(enabled()&&data!=null&&data.account().equals(owner.account())) {
                List<Integer> modes=new ArrayList<>();if(Boolean.TRUE.equals(nightAvailable.get(a)))modes.add(0);if(!data.points().isEmpty())modes.add(1);if(!data.body().isEmpty())modes.add(2);
                if(modes.size()>1){SubMenu choices=menu.addSubMenu(Menu.NONE,bodyMenuId,Menu.NONE,"温度类型");choices.getItem().setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                    for(int mode:modes){MenuItem item=choices.add(mode==0?"夜间腕温":mode==1?"皮肤温度（单次测量）":"体温（华为分析）");item.setCheckable(true).setChecked(a.getIntent().getIntExtra(MODE_EXTRA,1)==mode);
                        item.setOnMenuItemClickListener(v->{a.getIntent().putExtra(MODE_EXTRA,mode);a.recreate();return true;});}return true;}
            }return result;
        }));
        app.registerActivityLifecycleCallbacks(this);
    }
    private void installNightRows(Map<String,String> symbols)throws Exception {
        for(String key:List.of("WristStatMapper","WristLastMapper")){String reference=symbols.get(key);if(reference==null)continue;String[] ref=reference.split("#");
            handles.add(HealthSyncHooks.hook(module,Class.forName(ref[0],false,loader).getDeclaredMethod(ref[1],Object.class),"healthsync.wrist.native.night."+key).intercept(chain->{
                Object result=chain.proceed();if(!enabled())return result;Object raw=call(chain.getArg(0),"getObj");if(!(raw instanceof List<?> input))return result;
                String uid=owner.account();List<Object> valid=new ArrayList<>();for(Object row:input){String source=(String)call(row,"getDataClient");long value=((Number)call(row,"getWristTemperature")).longValue(),base=((Number)call(row,"getDayBaseLineWristTemperature")).longValue();
                    if(uid.equals(call(row,"getSsoid"))&&source!=null&&source.matches("WatchLink:[0-9a-f]{64}")&&value>=2000&&value<=4200&&base>=2000&&base<=4200)valid.add(row);
                }
                if(valid.isEmpty())return result;
                if(result instanceof List<?> output){Map<Integer,Object> days=new TreeMap<>();for(Object row:output)days.put(((Number)call(row,"getDate")).intValue(),row);
                    for(Object row:valid){int date=((Number)call(row,"getDate")).intValue();Object prior=days.get(date);if(prior==null||((Number)call(prior,"getDayBaseLineWristTemperature")).intValue()==0)days.put(date,row);}return new ArrayList<>(days.values());}
                if(key.equals("WristLastMapper")&&((Number)call(result,"getDayBaseLineWristTemperature")).intValue()==0)return valid.get(0);
                return result;
            }));
        }
    }
    private static Method unique(Class<?> c,Class<?> result,Class<?>...args){var found=Arrays.stream(c.getDeclaredMethods()).filter(m->m.getReturnType()==result&&Arrays.equals(m.getParameterTypes(),args)).toList();if(found.size()!=1)throw new IllegalStateException("WRIST_NATIVE_CONTRACT");return found.get(0);}
    private Object call(Object target,String name,Class<?>[] args,Object...values)throws Exception{return HostDatabase.call(target,name,args,values);}
    private Object call(Object target,String name)throws Exception{return HostDatabase.call(target,name);}
    private void load(Activity a){if(!enabled())return;try{if(call(a,"getFamilyConfig")!=null)return;}catch(Exception e){failure("ACCOUNT",e);return;}worker.execute(()->{try{var data=owner.loadWrist();boolean night=owner.hasNightWrist();main.post(()->{try{
        if(!enabled()||a.isFinishing()||a.isDestroyed()||!data.account().equals(owner.account()))return;
        available.put(a,data);nightAvailable.put(a,night);
        int mode=a.getIntent().getIntExtra(MODE_EXTRA,night?0:!data.points().isEmpty()?1:2);
        if(mode==0&&!night||mode==1&&data.points().isEmpty()||mode==2&&data.body().isEmpty())mode=night?0:!data.points().isEmpty()?1:2;
        a.getIntent().putExtra(MODE_EXTRA,mode);a.invalidateOptionsMenu();boolean core=mode==2;
        if(mode==0||core&&data.body().isEmpty()||!core&&data.points().isEmpty())return;
        pages.put(a,core?new OHealthUiBridge.WristSnapshot(data.account(),data.body(),data.body()):data);
        for(String id:List.of("lib_base_toolbar","lib_base_collapsing_toolbar_layout")){View v=find(a,id);if(v!=null)call(v,"setTitle",new Class<?>[]{CharSequence.class},core?"体温":"皮肤温度");}a.invalidateOptionsMenu();
        for(Fragment f:List.copyOf(fragments.values()))if(f.activity==a&&f.root.isAttachedToWindow()){call(f.target,"initData");queue(f);}
    }catch(Exception e){failure("LOAD",e);}});}catch(Exception e){failure("READ",e);}});}
    private View find(Activity a,String id){return a.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));}
    private View find(View root,String id){return root.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));}
    private void text(View root,String id,String value){View v=find(root,id);if(v instanceof TextView t){t.setText(value);t.setVisibility(View.VISIBLE);}}
    private void visible(View root,String id,int value){View v=find(root,id);if(v!=null)v.setVisibility(value);}
    private void queue(Fragment f){if(!queued.add(f.root))return;main.post(()->{queued.remove(f.root);if(absolute(f.activity)&&f.root.isAttachedToWindow())try{render(f);}catch(Exception e){failure("RENDER",e);}});}
    private void queueChart(View v){if(!queued.add(v))return;main.post(()->{queued.remove(v);Activity a=activity(v.getContext());if(!absolute(a)||!v.isAttachedToWindow())return;try{
        for(Fragment f:fragments.values())if(f.activity==a&&contains(f.root,v)){Range r=charts.get(v);if(f.day&&r!=null&&r.from>0){draw(v,r.from,r.until,pages.get(a).points(),true);}else if(f.from>0)draw(v,f.from,f.until,pages.get(a).points(),false);return;}
    }catch(Exception e){failure("CHART",e);}});}
    private static boolean contains(View root,View child){for(View v=child;v!=null;v=v.getParent() instanceof View p?p:null)if(v==root)return true;return false;}
    private void render(Fragment f)throws Exception {
        if(f.from<=0)return;var data=pages.get(f.activity);var points=data.points().stream().filter(p->p.time()>=f.from&&p.time()<=f.until).toList();
        text(f.root,"health_wrist_t_range_text",body(f.activity)?"体温范围 · 华为分析":f.day?"皮肤温度 · 单次测量":"皮肤温度范围");
        String value=points.isEmpty()?"暂无测量":String.format(Locale.getDefault(),"%.2f",points.get(points.size()-1).value()/100.0);
        if(!f.day&&!points.isEmpty()){int min=points.stream().mapToInt(OHealthUiBridge.WristPoint::value).min().orElseThrow(),max=points.stream().mapToInt(OHealthUiBridge.WristPoint::value).max().orElseThrow();value=min==max?String.format(Locale.getDefault(),"%.2f",min/100.0):String.format(Locale.getDefault(),"%.2f–%.2f",min/100.0,max/100.0);}
        text(f.root,"tv_health_wrist_t_range",value);text(f.root,"tv_health_wrist_unit","℃");visible(f.root,"tv_health_wrist_unit",points.isEmpty()?View.GONE:View.VISIBLE);
        for(String id:List.of("health_wrist_t_explanation_Layout","about_wrist_temperature_layout","health_wrist_t_explanation","health_wrist_t_view_explanation","maskLayer_view","wrist_state_cardview","wrist_detail_data_layout","data_detail_layout"))visible(f.root,id,View.GONE);
        if(f.day){visible(f.root,"no_data_detail_layout",View.VISIBLE);text(f.root,"no_data_detail_title1",body(f.activity)?"华为运动健康 · 体温分析结果":"华为运动健康 · 单次测量");text(f.root,"no_data_detail_title2",points.isEmpty()?"此日暂无温度记录":"共 "+points.size()+" 条记录");text(f.root,"no_data_detail_content1",points.isEmpty()?"请选择有记录的日期。":"最新记录 "+DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(points.get(points.size()-1).time()).atZone(ZoneId.systemDefault()))+(body(f.activity)?"\n保留华为已分析的体温，未重新推算。":"\n显示实际皮肤温度，独立于夜间腕温基线。"));}
        List<View> existing=new ArrayList<>();collectCharts(f.root,existing);for(View chart:existing){Range r=charts.get(chart);if(f.day&&r!=null&&r.from>0)draw(chart,r.from,r.until,data.points(),true);else draw(chart,f.from,f.until,data.points(),false);}
    }
    private void collectCharts(View root,List<View> out){if(root.getClass().getName().equals(CHART))out.add(root);else if(root instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)collectCharts(g.getChildAt(i),out);}
    private void draw(View chart,long from,long until,List<OHealthUiBridge.WristPoint> all,boolean day)throws Exception {
        if(until<=from)return;var points=all.stream().filter(p->p.time()>=from&&p.time()<=until).toList();painting=true;
        try{
            Range state=charts.computeIfAbsent(chart,k->new Range());if(state.original==null){Object x=call(chart,"getXAxis"),y=call(chart,"getAxisRight");state.original=new NativeChart(call(chart,"getRenderer"),call(chart,"getXAxisValueFormatter"),call(chart,"getYAxisValueFormatter"),call(chart,"getXAxisTimeUnit"),((Number)call(chart,"getXStart")).doubleValue(),((Number)call(x,"getAxisMinimum")).floatValue(),((Number)call(x,"getAxisMaximum")).floatValue(),((Number)call(y,"getAxisMinimum")).floatValue(),((Number)call(y,"getAxisMaximum")).floatValue(),call(chart,"getData"));}
            // These are the original XML-inflated chart and native MPAndroidChart renderer.
            Class<?> renderer=Class.forName("com.github.mikephil.charting.renderer.CombinedChartRenderer",false,loader);
            Object draw=renderer.getConstructor(Class.forName("com.github.mikephil.charting.charts.CombinedChart",false,loader),Class.forName("com.github.mikephil.charting.animation.ChartAnimator",false,loader),Class.forName("com.github.mikephil.charting.utils.ViewPortHandler",false,loader)).newInstance(chart,call(chart,"getAnimator"),call(chart,"getViewPortHandler"));
            call(chart,"setRenderer",new Class<?>[]{Class.forName("com.github.mikephil.charting.renderer.DataRenderer",false,loader)},draw);
            call(chart,"setIfDrawMask",new Class<?>[]{boolean.class},false);call(chart,"setDrawZeroGridLine",new Class<?>[]{boolean.class},false);call(chart,"setDrawMarkers",new Class<?>[]{boolean.class},false);
            Class<?> unit=Class.forName("com.heytap.health.core.widget.charts.data.TimeUnit",false,loader);call(chart,"setXAxisTimeUnit",new Class<?>[]{unit},unit.getField("SECOND").get(null));call(chart,"setXStart",new Class<?>[]{double.class},from/1000.0);
            call(chart,"setTimeXAxisMinimum",new Class<?>[]{long.class},from);call(chart,"setTimeXAxisMaximum",new Class<?>[]{long.class},until);call(chart,"setVisibleXRange",new Class<?>[]{float.class,float.class},(until-from)/1000f,(until-from)/1000f);call(chart,"moveViewToX",new Class<?>[]{float.class},0f);
            var setters=Arrays.stream(chart.getClass().getMethods()).filter(m->m.getName().equals("setXAxisValueFormatter")&&m.getParameterCount()==1&&m.getParameterTypes()[0].isInterface()).toList();if(setters.size()!=1)throw new IllegalStateException("WRIST_FORMATTER_CONTRACT");Class<?> formatter=setters.get(0).getParameterTypes()[0];
            for(boolean x:new boolean[]{true,false}){Object format=Proxy.newProxyInstance(loader,new Class<?>[]{formatter},(p,m,args)->{
                if(m.getReturnType()!=String.class||!Arrays.equals(m.getParameterTypes(),new Class<?>[]{double.class,int.class}))return m.getName().equals("toString")?"WatchLink temperature axis":null;
                double v=(Double)args[0];return x?(day&&v>=until/1000.0?"24:00":DateTimeFormatter.ofPattern(day?"HH:mm":until-from>180L*86400000?"M月":"MM-dd").format(Instant.ofEpochMilli((long)(v*1000)).atZone(ZoneId.systemDefault()))):String.format(Locale.getDefault(),"%.1f",v);
            });call(chart,x?"setXAxisValueFormatter":"setYAxisValueFormatter",new Class<?>[]{formatter},format);}
            if(until-from>180L*86400000)call(call(chart,"getXAxis"),"setLabelCount",new Class<?>[]{int.class,boolean.class},5,true);
            float min=points.isEmpty()?30:points.stream().mapToInt(OHealthUiBridge.WristPoint::value).min().orElseThrow()/100f,max=points.isEmpty()?38:points.stream().mapToInt(OHealthUiBridge.WristPoint::value).max().orElseThrow()/100f;
            float low=(float)Math.floor(min-.5),high=(float)Math.ceil(max+.5);Object axis=call(chart,"getAxisRight");call(axis,"setAxisMinimum",new Class<?>[]{float.class},low);call(axis,"setAxisMaximum",new Class<?>[]{float.class},high);call(chart,"setYAxisRightValues",new Class<?>[]{float[].class},new float[]{low,(low+high)/2,high});
            Class<?> point=Class.forName("com.heytap.health.core.widget.charts.data.TimeStampedData",false,loader);List<Object> values=new ArrayList<>();for(var p:points)values.add(point.getConstructor(long.class,float.class).newInstance(p.time(),p.value()/100f));call(chart,"setEntryData",new Class<?>[]{List.class},values);
            Object data=call(chart,"getData"),line=data==null?null:call(data,"getLineData");
            if(line==null||((Number)call(line,"getDataSetCount")).intValue()==0){chart.invalidate();return;}
            Object set=call(line,"getDataSetByIndex",new Class<?>[]{int.class},0);if(set==null){chart.invalidate();return;}call(set,"setDrawCircles",new Class<?>[]{boolean.class},true);call(set,"setCircleRadius",new Class<?>[]{float.class},4f);call(set,"setCircleColor",new Class<?>[]{int.class},Color.rgb(54,126,210));call(set,"setColor",new Class<?>[]{int.class},Color.TRANSPARENT);
            call(chart,"notifyDataSetChanged");chart.invalidate();
        }finally{painting=false;}
    }
    private static long startDay(long t){return Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();}
    private void restoreChart(View chart,Range state)throws Exception {NativeChart s=state.original;if(s==null)return;state.original=null;
        call(chart,"setRenderer",new Class<?>[]{Class.forName("com.github.mikephil.charting.renderer.DataRenderer",false,loader)},s.renderer);
        Class<?> formatter=Arrays.stream(chart.getClass().getMethods()).filter(m->m.getName().equals("setXAxisValueFormatter")&&m.getParameterCount()==1).findFirst().orElseThrow().getParameterTypes()[0];
        call(chart,"setXAxisValueFormatter",new Class<?>[]{formatter},s.xFormat);call(chart,"setYAxisValueFormatter",new Class<?>[]{formatter},s.yFormat);call(chart,"setXAxisTimeUnit",new Class<?>[]{s.unit.getClass()},s.unit);call(chart,"setXStart",new Class<?>[]{double.class},s.start);
        Object x=call(chart,"getXAxis"),y=call(chart,"getAxisRight");call(x,"setAxisMinimum",new Class<?>[]{float.class},s.xMin);call(x,"setAxisMaximum",new Class<?>[]{float.class},s.xMax);call(y,"setAxisMinimum",new Class<?>[]{float.class},s.yMin);call(y,"setAxisMaximum",new Class<?>[]{float.class},s.yMax);call(chart,"setYAxisRightValues",new Class<?>[]{float[].class},new float[]{-2.05f,0,2.05f});
        if(s.data==null)call(chart,"clear");else call(chart,"setData",new Class<?>[]{Class.forName("com.github.mikephil.charting.data.ChartData",false,loader)},s.data);
    }
    private static long nextDay(long t){return Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()-1;}
    private void failure(String step,Exception e){Throwable cause=e;while(cause.getCause()!=null)cause=cause.getCause();ProbeLog.info("HEALTH_SYNC_WRIST_NATIVE_"+step+"_FAILED error="+cause.getClass().getSimpleName()+" at="+(cause.getStackTrace().length==0?"unknown":cause.getStackTrace()[0]));}
    @Override public void onActivityDestroyed(Activity a){pages.remove(a);available.remove(a);nightAvailable.remove(a);fragments.values().removeIf(f->f.activity==a);models.values().removeIf(f->!fragments.containsKey(f));charts.keySet().removeIf(v->activity(v.getContext())==a);queued.removeIf(v->activity(v.getContext())==a);}
    @Override public void onActivityResumed(Activity a){if(pages.containsKey(a))load(a);}
    @Override public void onActivityCreated(Activity a,Bundle b){} @Override public void onActivityStarted(Activity a){} @Override public void onActivityPaused(Activity a){} @Override public void onActivityStopped(Activity a){} @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    @Override public void close(){closed=true;worker.shutdownNow();app.unregisterActivityLifecycleCallbacks(this);CountDownLatch done=new CountDownLatch(1);Runnable teardown=()->{try{for(var entry:charts.entrySet())try{restoreChart(entry.getKey(),entry.getValue());}catch(Exception e){failure("RESTORE",e);}handles.forEach(XposedInterface.HookHandle::unhook);handles.clear();for(Activity a:pages.keySet())if(!a.isFinishing()&&!a.isDestroyed())a.finish();pages.clear();available.clear();nightAvailable.clear();fragments.clear();models.clear();charts.clear();queued.clear();}finally{done.countDown();}};if(Looper.myLooper()==Looper.getMainLooper())teardown.run();else{main.post(teardown);try{done.await(1,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}}
}
