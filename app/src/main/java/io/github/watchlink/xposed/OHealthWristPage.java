package io.github.watchlink.xposed;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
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
    private static final String TAG="io.github.watchlink.temperature.";
    private final Map<Activity,View> selectors=new WeakHashMap<>();
    private final Map<View,CharSequence> titles=new WeakHashMap<>();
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
    private static final class Range {long from,until;NativeChart original;final List<Undo> undo=new ArrayList<>();
        List<TemperatureSeries.Day> days=List.of();boolean body;int color;}
    @FunctionalInterface private interface Undo {void restore()throws Exception;}
    private record ViewState(int visibility,ViewGroup.LayoutParams layout){void restore(View v){v.setVisibility(visibility);v.setLayoutParams(layout);}}
    private record NativeChart(Object renderer,Object xFormat,Object yFormat,Object unit,double start,float xMin,float xMax,float yMin,float yMax,Object data){}
    private static final class Fragment {final Object target;final Activity activity;final View root;final boolean day;long from,until;boolean expanded;LinearLayout header,cards;TextView selected;
        final Map<View,ViewState> views=new LinkedHashMap<>();final List<View> injected=new ArrayList<>();Fragment(Object t,Activity a,View v,boolean d){target=t;activity=a;root=v;day=d;}}
    OHealthWristPage(XposedInterface m,ClassLoader l,Context a,SharedPreferences s,OHealthUiBridge o){module=m;loader=l;app=(Application)a;settings=s;owner=o;worker.allowCoreThreadTimeOut(true);}
    private boolean enabled(){return !closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.WRIST,false);}
    private boolean absolute(Activity a){try{var data=pages.get(a);return enabled()&&data!=null&&data.account().equals(owner.account());}catch(Exception e){return false;}}
    private boolean body(Activity a){return a.getIntent().getIntExtra(MODE_EXTRA,1)==2;}
    private Activity activity(Context c){while(c instanceof ContextWrapper w){if(c instanceof Activity a)return a;c=w.getBaseContext();}return c instanceof Activity a?a:null;}
    @androidx.annotation.WorkerThread
    void install(Map<String,String> symbols)throws Exception {
        installNightRows(symbols);
        Class<?> activity=Class.forName(ACTIVITY,false,loader),vm=Class.forName("com.heytap.health.wrist_temperature.viewmodel.WristHistoryViewModel",false,loader);
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreate",Bundle.class),"healthsync.wrist.native.open").intercept(chain->{Object result=chain.proceed();load((Activity)chain.getThisObject());return result;}));
        Class<?> function=Class.forName("kotlin.jvm.functions.Function1",false,loader);
        Method bounds=unique(vm,void.class,function);
        handles.add(HealthSyncHooks.hook(module,bounds,"healthsync.wrist.native.bounds").intercept(chain->{
            Fragment f=fragments.get(models.get(chain.getThisObject()));
            if(f==null||!absolute(f.activity))return chain.proceed();
            var points=pages.get(f.activity).points();if(points.isEmpty())return chain.proceed();Object callback=chain.getArg(0);
            Object pair=Class.forName("kotlin.Pair",false,loader).getConstructor(Object.class,Object.class).newInstance(points.get(0).time(),points.get(points.size()-1).time());
            main.post(()->{try{if(absolute(f.activity)&&f.root.isAttachedToWindow())call(callback,"invoke",new Class<?>[]{Object.class},pair);}catch(Exception e){failure("BOUNDS",e);}});return null;
        }));
        for(String name:List.of("WristTemperatureHistoryDayFragment","WristTemperatureHistoryBaseFragment","WristTemperatureHistoryWeekFragment","WristTemperatureHistoryMonthFragment","WristTemperatureHistoryYearFragment")) {
            Class<?> type=Class.forName(UI+name,false,loader);boolean day=name.endsWith("DayFragment");
            try{handles.add(HealthSyncHooks.hook(module,type.getDeclaredMethod("initView",View.class),"healthsync.wrist.native.fragment."+name).intercept(chain->{Object result=chain.proceed();Object target=chain.getThisObject();Activity a=(Activity)call(target,"getActivity");if(a!=null&&ACTIVITY.equals(a.getClass().getName())){
                // Family pages keep their own account and native interpretation.
                if(call(a,"getFamilyConfig")!=null)return result;
                Fragment old=fragments.get(target);if(old!=null)restoreFragment(old);
                Fragment f=new Fragment(target,a,(View)chain.getArg(0),day);fragments.put(target,f);
                for(Class<?> c=target.getClass();c!=null;c=c.getSuperclass())for(Field field:c.getDeclaredFields())if(field.getType()==vm){field.setAccessible(true);Object value=field.get(target);if(value!=null)models.put(value,target);}
            }return result;}));}catch(NoSuchMethodException inherited){}
            for(Method method:type.getDeclaredMethods())if(!Modifier.isAbstract(method.getModifiers())&&method.getReturnType()==void.class&&(day&&Arrays.equals(method.getParameterTypes(),new Class<?>[]{long.class})||!day&&Arrays.equals(method.getParameterTypes(),new Class<?>[]{long.class,long.class})))
                handles.add(HealthSyncHooks.hook(module,method,"healthsync.wrist.native.period."+name+"."+method.getName()).intercept(chain->{Object result=chain.proceed();Fragment f=fragments.get(chain.getThisObject());if(f!=null){
                    long from=(Long)chain.getArg(0);if(from>0){f.from=day?startDay(from):from;f.until=day?nextDay(from):(Long)chain.getArg(1);f.expanded=false;queue(f);}
                }return result;}));
        }
        Class<?> chart=Class.forName(CHART,false,loader);
        // The stock temperature setters cast to the proprietary delta renderer. The manual
        // mode uses the host's ordinary CombinedChartRenderer on the same chart instance.
        for(String method:List.of("setIfDrawMask","setChartType","setMaskColor"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,method.equals("setIfDrawMask")?boolean.class:int.class),"healthsync.wrist.native.delta."+method).intercept(chain->{View v=(View)chain.getThisObject();Range state=charts.get(v);if(closed&&state!=null&&state.original!=null)restoreChart(v,state);return absolute(activity(v.getContext()))?null:chain.proceed();}));
        for(String method:List.of("setTimeXAxisMinimum","setTimeXAxisMaximum"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,long.class),"healthsync.wrist.native."+method).intercept(chain->{Object result=chain.proceed();if(!painting){View v=(View)chain.getThisObject();Range r=charts.computeIfAbsent(v,k->new Range());if(method.endsWith("Minimum"))r.from=(Long)chain.getArg(0);else r.until=(Long)chain.getArg(0);}return result;}));
        for(String method:List.of("setEntryData","setEntryDataYeat"))handles.add(HealthSyncHooks.hook(module,chart.getDeclaredMethod(method,List.class),"healthsync.wrist.native."+method).intercept(chain->{
            View v=(View)chain.getThisObject();if(!painting&&absolute(activity(v.getContext()))){queueChart(v);return null;}return chain.proceed();
        }));
        handles.add(HealthSyncHooks.hook(module,Class.forName("com.heytap.health.core.widget.charts.ControllableOffsetCombinedChart",false,loader).getDeclaredMethod("onDraw",Canvas.class),"healthsync.wrist.native.ranges").intercept(chain->{
            Object result=chain.proceed();View view=(View)chain.getThisObject();Range state=charts.get(view);
            if(!closed&&state!=null&&state.original!=null&&absolute(activity(view.getContext())))try{drawRanges(view,(Canvas)chain.getArg(0),state);}catch(Exception e){failure("RANGES",e);}return result;
        }));
        handles.add(HealthSyncHooks.hook(module,activity.getDeclaredMethod("onCreateOptionsMenu",Menu.class),"healthsync.wrist.native.menu").intercept(chain->absolute((Activity)chain.getThisObject())?false:chain.proceed()));
        app.registerActivityLifecycleCallbacks(this);
    }
    private void installNightRows(Map<String,String> symbols)throws Exception {
        for(String key:List.of("WristStatMapper","WristLastMapper")){String reference=symbols.get(key);if(reference==null)continue;String[] ref=reference.split("#");
            handles.add(HealthSyncHooks.hook(module,Class.forName(ref[0],false,loader).getDeclaredMethod(ref[1],Object.class),"healthsync.wrist.native.night."+key).intercept(chain->{
                Object result=chain.proceed();if(!enabled())return result;Object raw=call(chain.getArg(0),"getObj");if(!(raw instanceof List<?> input))return result;
                String uid=owner.account();List<Object> valid=new ArrayList<>();for(Object row:input){String source=(String)call(row,"getDataClient");long value=((Number)call(row,"getWristTemperature")).longValue(),base=((Number)call(row,"getDayBaseLineWristTemperature")).longValue();
                    if(uid!=null&&uid.equals(call(row,"getSsoid"))&&source!=null&&source.matches("WatchLink:[0-9a-f]{64}")&&value>=2000&&value<=4200&&base>=2000&&base<=4200)valid.add(row);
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
    private void load(Activity a){
        if(!enabled())return;try{if(call(a,"getFamilyConfig")!=null)return;}catch(Exception e){failure("ACCOUNT",e);return;}
        try{worker.execute(()->{try{var data=owner.loadWrist();boolean night=owner.hasNightWrist();main.post(()->{try{
            if(!enabled()||a.isFinishing()||a.isDestroyed()||!Objects.equals(data.account(),owner.account()))return;
            available.put(a,data);nightAvailable.put(a,night);
            long skinTime=data.points().stream().mapToLong(OHealthUiBridge.WristPoint::time).max().orElse(-1),bodyTime=data.body().stream().mapToLong(OHealthUiBridge.WristPoint::time).max().orElse(-1);
            int preferred=night?0:bodyTime>skinTime?2:1;
            int mode=a.getIntent().getIntExtra(MODE_EXTRA,preferred);
            if(mode==0&&!night||mode==1&&data.points().isEmpty()||mode==2&&data.body().isEmpty())mode=preferred;
            switchMode(a,mode);installSelector(a);
        }catch(Exception e){failure("LOAD",e);}});}catch(Exception e){failure("READ",e);}});}catch(RejectedExecutionException ignored){}
    }
    private void switchMode(Activity a,int mode)throws Exception {
        var data=available.get(a);if(data==null||!Objects.equals(data.account(),owner.account()))return;
        a.getIntent().putExtra(MODE_EXTRA,mode);
        pages.remove(a); // Restore while native delta operations are allowed.
        for(Fragment f:List.copyOf(fragments.values()))if(f.activity==a){restoreFragment(f);f.expanded=false;}
        if(mode!=0&&!(mode==2?data.body():data.points()).isEmpty())pages.put(a,mode==2?new OHealthUiBridge.WristSnapshot(data.account(),data.body(),data.body()):data);
        for(String name:List.of("lib_base_toolbar","lib_base_collapsing_toolbar_layout")){View v=find(a,name);if(v!=null){if(!titles.containsKey(v))titles.put(v,(CharSequence)call(v,"getTitle"));call(v,"setTitle",new Class<?>[]{CharSequence.class},mode==0?titles.get(v):mode==1?"皮肤温度":"体温");}}
        a.invalidateOptionsMenu();
        for(Fragment f:List.copyOf(fragments.values()))if(f.activity==a&&f.root.isAttachedToWindow()){
            if(mode==0||f.from<=0)call(f.target,"initData");else queue(f);
        }
        installSelector(a);
    }
    private void installSelector(Activity a){
        View old=selectors.remove(a);if(old!=null&&old.getParent() instanceof ViewGroup p)p.removeView(old);
        var data=available.get(a);if(data==null)return;List<Integer> modes=new ArrayList<>();if(Boolean.TRUE.equals(nightAvailable.get(a)))modes.add(0);if(!data.points().isEmpty())modes.add(1);if(!data.body().isEmpty())modes.add(2);if(modes.size()<2)return;
        View tab=find(a,"segment_wrist_temperature_history");if(tab==null||!(tab.getParent() instanceof ViewGroup parent))return;
        View duplicate=parent.findViewWithTag(TAG+"selector");if(duplicate!=null)parent.removeView(duplicate);
        LinearLayout shell=new LinearLayout(a);shell.setTag(TAG+"selector");shell.setPadding(dp(a,16),dp(a,8),dp(a,16),dp(a,8));
        LinearLayout bar=new LinearLayout(a);bar.setPadding(dp(a,3),dp(a,3),dp(a,3),dp(a,3));bar.setBackground(round(a,cardColor(a),24));shell.addView(bar,new LinearLayout.LayoutParams(-1,-2));
        int selected=a.getIntent().getIntExtra(MODE_EXTRA,1);
        for(int mode:modes){TextView t=label(a,mode==0?"夜间腕温":mode==1?"皮肤温度":"体温",14);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(a,40));t.setSelected(mode==selected);t.setTextColor(mode==selected?accent(a):secondary(a));t.setBackground(round(a,mode==selected?tint(accent(a),35):Color.TRANSPARENT,20));bar.addView(t,new LinearLayout.LayoutParams(0,-2,1));t.setOnClickListener(v->{if(!enabled())return;try{switchMode(a,mode);}catch(Exception e){failure("MODE",e);}});}
        parent.addView(shell,parent.indexOfChild(tab)+1,new ViewGroup.LayoutParams(-1,-2));selectors.put(a,shell);
    }
    private View find(Activity a,String id){return a.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));}
    private View find(View root,String id){return root.findViewById(app.getResources().getIdentifier(id,"id",app.getPackageName()));}
    private void remember(Fragment f,View v){if(v!=null)f.views.putIfAbsent(v,new ViewState(v.getVisibility(),v.getLayoutParams()));}
    private void hide(Fragment f,View v){if(v!=null){remember(f,v);v.setVisibility(View.GONE);}}
    private void queue(Fragment f){if(!queued.add(f.root))return;main.post(()->{queued.remove(f.root);if(absolute(f.activity)&&f.root.isAttachedToWindow())try{render(f);}catch(Exception e){failure("RENDER",e);revert(f.activity);}});}
    private void queueChart(View v){for(Fragment f:fragments.values())if(contains(f.root,v)){queue(f);return;}}
    private static boolean contains(View root,View child){for(View v=child;v!=null;v=v.getParent() instanceof View p?p:null)if(v==root)return true;return false;}
    private List<TemperatureSeries.Sample> samples(Activity a){var data=pages.get(a);return data==null?List.of():data.points().stream().map(p->new TemperatureSeries.Sample(p.time(),p.value())).toList();}
    private void render(Fragment f)throws Exception {
        if(f.from<=0)return;var points=TemperatureSeries.between(samples(f.activity),f.from,f.until);var stats=TemperatureSeries.stats(points);
        ensurePanels(f);f.header.removeAllViews();f.cards.removeAllViews();
        for(String name:List.of("health_wrist_t_range_text","tv_health_wrist_t_range","tv_health_wrist_unit","health_stress_view_explanation","health_wrist_t_view_explanation","maskLayer_view","health_wrist_t_explanation","loading_health_wrist_t_history"))hide(f,find(f.root,name));
        LinearLayout headline=new LinearLayout(f.activity);headline.setGravity(Gravity.CENTER_VERTICAL);
        String value=stats.count()==0?"暂无测量":f.day?degrees(stats.latest().value()):degrees(stats.min())+"–"+degrees(stats.max());
        TextView number=label(f.activity,value+(stats.count()>0?" ℃":""),f.day?32:28);headline.addView(number,new LinearLayout.LayoutParams(-2,-2));
        if(f.day&&stats.count()>0){String status=body(f.activity)?(stats.latest().value()<3730?"正常 (<37.3℃)":"偏高 (≥37.3℃)"):"单次测量";TextView badge=label(f.activity,status,11);badge.setTextColor(accent(f.activity));badge.setPadding(dp(f.activity,7),dp(f.activity,4),dp(f.activity,7),dp(f.activity,4));badge.setBackground(round(f.activity,tint(accent(f.activity),28),12));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.leftMargin=dp(f.activity,8);headline.addView(badge,lp);}
        f.header.addView(headline);TextView subtitle=label(f.activity,stats.count()==0?"当前周期暂无记录":f.day?time(stats.latest().time(),"HH:mm")+" · 共 "+stats.count()+" 次测量":"共 "+stats.count()+" 次测量 · "+TemperatureSeries.days(points,ZoneId.systemDefault()).size()+" 天",13);subtitle.setTextColor(secondary(f.activity));f.header.addView(subtitle);
        f.selected=label(f.activity,"轻触或拖动图表查看测量",12);f.selected.setTextColor(secondary(f.activity));f.selected.setMinHeight(dp(f.activity,32));f.header.addView(f.selected);
        if(!f.day){LinearLayout summary=card(f);LinearLayout columns=new LinearLayout(f.activity);String[] labels={"平均","最高","最低"};double[] values={stats.mean(),stats.max(),stats.min()};for(int i=0;i<3;i++){LinearLayout column=new LinearLayout(f.activity);column.setOrientation(LinearLayout.VERTICAL);column.setGravity(Gravity.CENTER);TextView title=label(f.activity,labels[i],13);title.setTextColor(secondary(f.activity));column.addView(title);column.addView(label(f.activity,stats.count()==0?"—":degrees(values[i])+" ℃",18));columns.addView(column,new LinearLayout.LayoutParams(0,-2,1));}summary.addView(columns);}
        LinearLayout records=card(f);records.addView(label(f.activity,"测量记录",16));
        if(points.isEmpty()){TextView empty=label(f.activity,"此周期暂无测量记录",14);empty.setTextColor(secondary(f.activity));empty.setGravity(Gravity.CENTER);empty.setPadding(0,dp(f.activity,24),0,dp(f.activity,24));records.addView(empty);}
        else {int count=f.expanded?points.size():Math.min(10,points.size());for(int i=0;i<count;i++){var p=points.get(points.size()-1-i);LinearLayout row=new LinearLayout(f.activity);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(f.activity,12),0,dp(f.activity,12));TextView stamp=label(f.activity,time(p.time(),f.day?"HH:mm:ss":"MM-dd HH:mm:ss"),13);stamp.setTextColor(secondary(f.activity));row.addView(stamp,new LinearLayout.LayoutParams(0,-2,1));row.addView(label(f.activity,degrees(p.value())+" ℃",16));TextView source=label(f.activity,body(f.activity)?"  华为体温":"  皮肤温度",12);source.setTextColor(secondary(f.activity));row.addView(source);records.addView(row);}
            if(points.size()>10){TextView expand=label(f.activity,f.expanded?"收起":"展开全部（"+points.size()+"）",14);expand.setTextColor(accent(f.activity));expand.setGravity(Gravity.CENTER);expand.setMinHeight(dp(f.activity,44));expand.setOnClickListener(v->{f.expanded=!f.expanded;queue(f);});records.addView(expand);}}
        LinearLayout note=card(f);TextView explanation=label(f.activity,body(f.activity)?"体温：保留华为运动健康的分析结果，未从皮肤温度换算。37.3 ℃ 为展示参考线。":"皮肤温度：显示真实单次测量，不等同于体温。夜间腕温显示相对个人基线的变化，可在上方切换。",12);explanation.setTextColor(secondary(f.activity));note.addView(explanation);
        List<View> all=new ArrayList<>();collectCharts(f.root,all);for(View chart:all){Range r=charts.get(chart);long from=f.day&&r!=null&&r.from>0?r.from:f.from,until=f.day&&r!=null&&r.until>from?r.until:f.until;draw(chart,from,until,samples(f.activity),f);}
    }
    private void ensurePanels(Fragment f)throws Exception {
        ViewGroup content=(ViewGroup)find(f.root,f.day?"ll_wrist_day_content":"wrist_detail_data_layout");
        if(content!=null){for(int i=0;i<content.getChildCount();i++)if(content.getChildAt(i)!=f.cards)hide(f,content.getChildAt(i));remember(f,content);content.setVisibility(View.VISIBLE);}
        if(f.header!=null)return;
        ViewGroup range=(ViewGroup)find(f.root,"ll_range_container");View chart=find(f.root,f.day?"health_wrist_day_chart":"health_wrist_base_chart");
        if(range==null||chart==null||content==null)throw new IllegalStateException("WRIST_LAYOUT_CONTRACT");
        View orphan=content.findViewWithTag(TAG+"cards");if(orphan!=null)content.removeView(orphan);
        orphan=range.findViewWithTag(TAG+"header");if(orphan!=null)range.removeView(orphan);
        f.cards=new LinearLayout(f.activity);f.cards.setOrientation(LinearLayout.VERTICAL);f.cards.setTag(TAG+"cards");f.injected.add(f.cards);content.addView(f.cards,new ViewGroup.LayoutParams(-1,-2));
        f.header=new LinearLayout(f.activity);f.header.setOrientation(LinearLayout.VERTICAL);f.header.setTag(TAG+"header");f.header.setId(View.generateViewId());f.injected.add(f.header);
        Class<?> lp=Class.forName("androidx.constraintlayout.widget.ConstraintLayout$LayoutParams",false,loader);
        Object headerParams=lp.getConstructor(int.class,int.class).newInstance(0,-2);lp.getField("startToStart").setInt(headerParams,0);lp.getField("endToEnd").setInt(headerParams,0);lp.getField("topToTop").setInt(headerParams,0);range.addView(f.header,(ViewGroup.LayoutParams)headerParams);
        remember(f,chart);Object chartParams=lp.getConstructor(lp).newInstance(chart.getLayoutParams());lp.getField("topToTop").setInt(chartParams,-1);lp.getField("topToBottom").setInt(chartParams,f.header.getId());chart.setLayoutParams((ViewGroup.LayoutParams)chartParams);
    }
    private LinearLayout card(Fragment f){LinearLayout card=new LinearLayout(f.activity);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(f.activity,16),dp(f.activity,16),dp(f.activity,16),dp(f.activity,16));card.setBackground(round(f.activity,cardColor(f.activity),dimension(f.activity,"coui_round_corner_xl",16)/f.activity.getResources().getDisplayMetrics().density));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(f.activity,12);f.cards.addView(card,lp);return card;}
    private static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    private int dimension(Context c,String name,int fallback){int id=c.getResources().getIdentifier(name,"dimen",app.getPackageName());return id==0?dp(c,fallback):c.getResources().getDimensionPixelSize(id);}
    private int themed(Context c,int attr){android.util.TypedValue value=new android.util.TypedValue();if(!c.getTheme().resolveAttribute(attr,value,true))throw new IllegalStateException("WRIST_THEME_CONTRACT");return value.resourceId!=0?c.getColor(value.resourceId):value.data;}
    private int cardColor(Context c){int id=c.getResources().getIdentifier("lib_base_card_white_bg_3","color",app.getPackageName());return id==0?themed(c,android.R.attr.colorBackground):c.getColor(id);}
    private int secondary(Context c){return themed(c,android.R.attr.textColorSecondary);}
    private boolean dark(Context c){return (c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;}
    private int accent(Context c){return dark(c)?Color.rgb(255,155,132):Color.rgb(223,105,81);}
    private static int tint(int color,int alpha){return (color&0xffffff)|(alpha<<24);}
    private GradientDrawable round(Context c,int color,float radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    private TextView label(Context c,String text,float size){TextView v=new TextView(c);v.setText(text);v.setTextSize(size);v.setTextColor(themed(c,android.R.attr.textColorPrimary));v.setFontFeatureSettings("tnum");return v;}
    private static String degrees(double value){return String.format(Locale.getDefault(),"%.2f",value/100);}
    private static String time(long stamp,String pattern){return DateTimeFormatter.ofPattern(pattern).format(Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()));}
    private void collectCharts(View root,List<View> out){if(root.getClass().getName().equals(CHART))out.add(root);else if(root instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)collectCharts(g.getChildAt(i),out);}
    private void preserve(Range state,Object target,String getter,String setter,Class<?> parameter)throws Exception {
        Object value=call(target,getter);state.undo.add(()->call(target,setter,new Class<?>[]{parameter},value));
    }
    private void capture(View chart,Range state)throws Exception {
        if(state.original!=null)return;
        Object x=call(chart,"getXAxis"),y=call(chart,"getAxisRight");
        state.original=new NativeChart(call(chart,"getRenderer"),call(chart,"getXAxisValueFormatter"),call(chart,"getYAxisValueFormatter"),call(chart,"getXAxisTimeUnit"),((Number)call(chart,"getXStart")).doubleValue(),((Number)call(x,"getAxisMinimum")).floatValue(),((Number)call(x,"getAxisMaximum")).floatValue(),((Number)call(y,"getAxisMinimum")).floatValue(),((Number)call(y,"getAxisMaximum")).floatValue(),call(chart,"getData"));
        preserve(state,chart,"isDrawMarkersEnabled","setDrawMarkers",boolean.class);
        preserve(state,chart,"isHighlightPerDragEnabled","setHighlightPerDragEnabled",boolean.class);
        preserve(state,chart,"isHighlightPerTapEnabled","setHighlightPerTapEnabled",boolean.class);
        preserve(state,chart,"getIfIntercept","setIfIntercept",boolean.class);
        preserve(state,chart,"getHighlighted","highlightValues",java.lang.reflect.Array.newInstance(Class.forName("com.github.mikephil.charting.highlight.Highlight",false,loader),0).getClass());
        float top=((Number)call(chart,"getExtraTopOffset")).floatValue()/chart.getResources().getDisplayMetrics().density;state.undo.add(()->call(chart,"setExtraTopOffset",new Class<?>[]{float.class},top));
        preserve(state,chart,"getMarker","setMarker",Class.forName("com.github.mikephil.charting.components.IMarker",false,loader));
        preserve(state,chart,"getOnTouchListener","setOnTouchListener",Class.forName("com.github.mikephil.charting.listener.ChartTouchListener",false,loader));
        preserve(state,chart,"getOnChartGestureListener","setOnChartGestureListener",Class.forName("com.github.mikephil.charting.listener.OnChartGestureListener",false,loader));
        Object animator=call(chart,"getAnimator");preserve(state,animator,"getPhaseX","setPhaseX",float.class);preserve(state,animator,"getPhaseY","setPhaseY",float.class);
        preserve(state,chart,"getRendererRightYAxis","setRendererRightYAxis",Class.forName("com.github.mikephil.charting.renderer.YAxisRenderer",false,loader));
        // MPAndroidChart exposes a setter but no getter for the value listener.
        Class<?> listener=Class.forName("com.github.mikephil.charting.listener.OnChartValueSelectedListener",false,loader);
        List<Field> listeners=new ArrayList<>();for(Class<?> c=chart.getClass();c!=null;c=c.getSuperclass())for(Field f:c.getDeclaredFields())if(f.getType()==listener&&!Modifier.isStatic(f.getModifiers()))listeners.add(f);
        if(listeners.size()!=1)throw new IllegalStateException("WRIST_LISTENER_CONTRACT");Field field=listeners.get(0);field.setAccessible(true);Object old=field.get(chart);state.undo.add(()->call(chart,"setOnChartValueSelectedListener",new Class<?>[]{listener},old));
        for(Object axis:List.of(x,y)){preserve(state,axis,"getTextColor","setTextColor",int.class);preserve(state,axis,"getGridColor","setGridColor",int.class);preserve(state,axis,"getGranularity","setGranularity",float.class);preserve(state,axis,"isGranularityEnabled","setGranularityEnabled",boolean.class);
            int count=((Number)call(axis,"getLabelCount")).intValue();boolean force=(Boolean)call(axis,"isForceLabelsEnabled");state.undo.add(()->call(axis,"setLabelCount",new Class<?>[]{int.class,boolean.class},count,force));}
        Object viewport=call(chart,"getViewPortHandler");Matrix matrix=new Matrix((Matrix)call(viewport,"getMatrixTouch"));state.undo.add(()->call(viewport,"refresh",new Class<?>[]{Matrix.class,View.class,boolean.class},matrix,chart,false));
    }
    private void draw(View chart,long from,long until,List<TemperatureSeries.Sample> all,Fragment f)throws Exception {
        if(until<=from)return;var points=TemperatureSeries.between(all,from,until);var days=TemperatureSeries.days(points,ZoneId.systemDefault());painting=true;
        Range state=charts.computeIfAbsent(chart,k->new Range());
        try{
            capture(chart,state);state.from=from;state.until=until;state.days=f.day?List.of():days;state.body=body(f.activity);state.color=accent(f.activity);
            Class<?> renderer=Class.forName("com.github.mikephil.charting.renderer.CombinedChartRenderer",false,loader);
            Object draw=renderer.getConstructor(Class.forName("com.github.mikephil.charting.charts.CombinedChart",false,loader),Class.forName("com.github.mikephil.charting.animation.ChartAnimator",false,loader),Class.forName("com.github.mikephil.charting.utils.ViewPortHandler",false,loader)).newInstance(chart,call(chart,"getAnimator"),call(chart,"getViewPortHandler"));
            call(chart,"setRenderer",new Class<?>[]{Class.forName("com.github.mikephil.charting.renderer.DataRenderer",false,loader)},draw);
            Class<?> dependency=Class.forName("com.github.mikephil.charting.components.YAxis$AxisDependency",false,loader);
            Object transformer=call(chart,"getTransformer",new Class<?>[]{dependency},dependency.getField("RIGHT").get(null));
            Class<?> yRenderer=Class.forName("com.github.mikephil.charting.renderer.YAxisRenderer",false,loader);
            Object axis=call(chart,"getAxisRight"),xAxis=call(chart,"getXAxis");
            call(chart,"setRendererRightYAxis",new Class<?>[]{yRenderer},yRenderer.getConstructor(Class.forName("com.github.mikephil.charting.utils.ViewPortHandler",false,loader),Class.forName("com.github.mikephil.charting.components.YAxis",false,loader),Class.forName("com.github.mikephil.charting.utils.Transformer",false,loader)).newInstance(call(chart,"getViewPortHandler"),axis,transformer));
            call(chart,"setOnChartGestureListener",new Class<?>[]{Class.forName("com.github.mikephil.charting.listener.OnChartGestureListener",false,loader)},(Object)null);
            call(chart,"setExtraTopOffset",new Class<?>[]{float.class},12f);
            call(chart,"setDrawMarkers",new Class<?>[]{boolean.class},true);call(chart,"setMarker",new Class<?>[]{Class.forName("com.github.mikephil.charting.components.IMarker",false,loader)},(Object)null);
            call(chart,"setHighlightPerDragEnabled",new Class<?>[]{boolean.class},true);call(chart,"setHighlightPerTapEnabled",new Class<?>[]{boolean.class},true);call(chart,"setIfIntercept",new Class<?>[]{boolean.class},false);
            Class<?> touch=Class.forName("com.github.mikephil.charting.listener.BarLineChartTouchListener",false,loader);
            Object listener=touch.getConstructor(Class.forName("com.github.mikephil.charting.charts.BarLineChartBase",false,loader),Matrix.class,float.class).newInstance(chart,call(call(chart,"getViewPortHandler"),"getMatrixTouch"),3f);
            call(chart,"setOnTouchListener",new Class<?>[]{Class.forName("com.github.mikephil.charting.listener.ChartTouchListener",false,loader)},listener);
            Class<?> unit=Class.forName("com.heytap.health.core.widget.charts.data.TimeUnit",false,loader);call(chart,"setXAxisTimeUnit",new Class<?>[]{unit},unit.getField("SECOND").get(null));call(chart,"setXStart",new Class<?>[]{double.class},from/1000.0);
            call(chart,"setTimeXAxisMinimum",new Class<?>[]{long.class},from);call(chart,"setTimeXAxisMaximum",new Class<?>[]{long.class},until);
            var setters=Arrays.stream(chart.getClass().getMethods()).filter(m->m.getName().equals("setXAxisValueFormatter")&&m.getParameterCount()==1&&m.getParameterTypes()[0].isInterface()).toList();if(setters.size()!=1)throw new IllegalStateException("WRIST_FORMATTER_CONTRACT");Class<?> formatter=setters.get(0).getParameterTypes()[0];
            for(boolean x:new boolean[]{true,false}){Object format=Proxy.newProxyInstance(loader,new Class<?>[]{formatter},(p,m,args)->{
                if(m.getDeclaringClass()==Object.class)return proxyObject(p,m,args);
                if(m.getReturnType()!=String.class||!Arrays.equals(m.getParameterTypes(),new Class<?>[]{double.class,int.class}))return null;
                double v=(Double)args[0];return x?(f.day&&v>=until/1000.0?"24:00":time((long)(v*1000),f.day?"HH:mm":until-from>180L*86400000?"M月":"MM-dd")):String.format(Locale.getDefault(),"%.1f",v);
            });call(chart,x?"setXAxisValueFormatter":"setYAxisValueFormatter",new Class<?>[]{formatter},format);}
            call(xAxis,"setLabelCount",new Class<?>[]{int.class,boolean.class},f.day?3:5,true);
            int grid=tint(secondary(f.activity),dark(f.activity)?65:40);for(Object a:List.of(xAxis,axis)){call(a,"setTextColor",new Class<?>[]{int.class},secondary(f.activity));call(a,"setGridColor",new Class<?>[]{int.class},grid);}
            var stats=TemperatureSeries.stats(points);float min=points.isEmpty()?30:stats.min()/100f,max=points.isEmpty()?38:stats.max()/100f;if(state.body){min=Math.min(min,37.3f);max=Math.max(max,37.3f);}
            float low=(float)Math.floor((min-.25f)*2)/2,high=(float)Math.ceil((max+.25f)*2)/2;call(axis,"setAxisMinimum",new Class<?>[]{float.class},low);call(axis,"setAxisMaximum",new Class<?>[]{float.class},high);call(axis,"setGranularity",new Class<?>[]{float.class},.1f);call(axis,"setLabelCount",new Class<?>[]{int.class,boolean.class},4,true);
            Class<?> point=Class.forName("com.heytap.health.core.widget.charts.data.TimeStampedData",false,loader);List<Object> values=new ArrayList<>();
            if(f.day)for(var p:points)values.add(point.getConstructor(long.class,float.class).newInstance(p.time(),p.value()/100f));
            else for(var day:days)values.add(point.getConstructor(long.class,float.class).newInstance(day.time(),(float)day.stats().mean()/100f));
            call(chart,"setEntryData",new Class<?>[]{List.class},values);
            Class<?> selected=Class.forName("com.github.mikephil.charting.listener.OnChartValueSelectedListener",false,loader);
            call(chart,"setOnChartValueSelectedListener",new Class<?>[]{selected},Proxy.newProxyInstance(loader,new Class<?>[]{selected},(proxy,m,args)->{
                if(m.getDeclaringClass()==Object.class)return proxyObject(proxy,m,args);
                if(!absolute(f.activity)||f.selected==null)return null;
                if(m.getName().equals("onValueSelected")&&args!=null&&args.length>=1){Object entry=args[0],data=call(entry,"getData");long stamp=((Number)call(data,"getTimestamp")).longValue();
                    if(f.day)f.selected.setText(time(stamp,"HH:mm:ss")+" · "+String.format(Locale.getDefault(),"%.2f ℃",((Number)call(entry,"getY")).floatValue()));
                    else for(var d:days)if(d.time()==stamp){f.selected.setText(time(stamp,"yyyy-MM-dd")+" · "+degrees(d.stats().min())+"–"+degrees(d.stats().max())+" ℃ · 平均 "+degrees(d.stats().mean())+" ℃");break;}
                }else if(m.getName().equals("onNothingSelected"))f.selected.setText("轻触或拖动图表查看测量");return null;
            }));
            Object data=call(chart,"getData"),line=data==null?null:call(data,"getLineData");
            if(line!=null&&((Number)call(line,"getDataSetCount")).intValue()>0){Object set=call(line,"getDataSetByIndex",new Class<?>[]{int.class},0);if(set!=null){
                Class<?> mode=Class.forName("com.github.mikephil.charting.data.LineDataSet$Mode",false,loader);call(set,"setMode",new Class<?>[]{mode},mode.getField("LINEAR").get(null));
                call(set,"setDrawCircles",new Class<?>[]{boolean.class},f.day);call(set,"setDrawCircleHole",new Class<?>[]{boolean.class},true);call(set,"setCircleRadius",new Class<?>[]{float.class},3.5f);call(set,"setCircleHoleRadius",new Class<?>[]{float.class},2f);call(set,"setCircleColor",new Class<?>[]{int.class},state.color);call(set,"setCircleHoleColor",new Class<?>[]{int.class},cardColor(f.activity));call(set,"setColor",new Class<?>[]{int.class},f.day?tint(state.color,180):Color.TRANSPARENT);call(set,"setLineWidth",new Class<?>[]{float.class},1.25f);
            }}
            Object animator=call(chart,"getAnimator");call(animator,"makeChartVisible");call(animator,"setPhaseX",new Class<?>[]{float.class},1f);
            call(chart,"notifyDataSetChanged");call(chart,"fitScreen");chart.invalidate();
        }finally{painting=false;}
    }
    private Object proxyObject(Object proxy,Method method,Object[] args){return switch(method.getName()){case "toString"->"WatchLink temperature presentation";case "hashCode"->System.identityHashCode(proxy);case "equals"->proxy==args[0];default->null;};}
    /** Capsules are drawn on the existing native chart canvas, using its exact right-axis transform. */
    private void drawRanges(View chart,Canvas canvas,Range state)throws Exception {
        if(state.days.isEmpty()&&!state.body)return;
        Object viewport=call(chart,"getViewPortHandler");RectF bounds=(RectF)call(viewport,"getContentRect");
        Class<?> dependency=Class.forName("com.github.mikephil.charting.components.YAxis$AxisDependency",false,loader);Object transformer=call(chart,"getTransformer",new Class<?>[]{dependency},dependency.getField("RIGHT").get(null));
        float[] positions=new float[state.days.size()*6+(state.body?4:0)];int offset=0;for(var d:state.days){float x=(d.time()-state.from)/1000f;positions[offset++]=x;positions[offset++]=d.stats().min()/100f;positions[offset++]=x;positions[offset++]=d.stats().max()/100f;positions[offset++]=x;positions[offset++]=(float)d.stats().mean()/100f;}
        if(state.body){positions[offset++]=0;positions[offset++]=37.3f;positions[offset++]=(state.until-state.from)/1000f;positions[offset]=37.3f;}
        call(transformer,"pointValuesToPixel",new Class<?>[]{float[].class},(Object)positions);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setStrokeCap(Paint.Cap.ROUND);int save=canvas.save();canvas.clipRect(bounds);
        if(state.body){int i=state.days.size()*6;paint.setColor(tint(state.color,120));paint.setStrokeWidth(dp(chart.getContext(),1));paint.setPathEffect(new DashPathEffect(new float[]{dp(chart.getContext(),4),dp(chart.getContext(),4)},0));canvas.drawLine(positions[i],positions[i+1],positions[i+2],positions[i+3],paint);paint.setPathEffect(null);}
        float daysWide=Math.max(1,java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(state.from).atZone(ZoneId.systemDefault()).toLocalDate(),Instant.ofEpochMilli(state.until).atZone(ZoneId.systemDefault()).toLocalDate())+1);
        float width=Math.max(1,Math.min(dp(chart.getContext(),8),bounds.width()/daysWide*.55f));
        for(int i=0;i<state.days.size();i++){int p=i*6;var d=state.days.get(i);if(d.stats().min()!=d.stats().max()){paint.setColor(tint(state.color,115));paint.setStrokeWidth(width);canvas.drawLine(positions[p],positions[p+1],positions[p+2],positions[p+3],paint);}paint.setColor(state.color);canvas.drawCircle(positions[p+4],positions[p+5],Math.max(1,width*.4f),paint);}
        canvas.restoreToCount(save);
    }
    private static long startDay(long t){return Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();}
    private static long nextDay(long t){return Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()-1;}
    private void restoreChart(View chart,Range state)throws Exception {
        NativeChart s=state.original;if(s==null)return;state.days=List.of();state.body=false;
        call(chart,"setRenderer",new Class<?>[]{Class.forName("com.github.mikephil.charting.renderer.DataRenderer",false,loader)},s.renderer);
        Class<?> formatter=Arrays.stream(chart.getClass().getMethods()).filter(m->m.getName().equals("setXAxisValueFormatter")&&m.getParameterCount()==1).findFirst().orElseThrow().getParameterTypes()[0];
        call(chart,"setXAxisValueFormatter",new Class<?>[]{formatter},s.xFormat);call(chart,"setYAxisValueFormatter",new Class<?>[]{formatter},s.yFormat);call(chart,"setXAxisTimeUnit",new Class<?>[]{s.unit.getClass()},s.unit);call(chart,"setXStart",new Class<?>[]{double.class},s.start);
        Object x=call(chart,"getXAxis"),y=call(chart,"getAxisRight");call(x,"setAxisMinimum",new Class<?>[]{float.class},s.xMin);call(x,"setAxisMaximum",new Class<?>[]{float.class},s.xMax);call(y,"setAxisMinimum",new Class<?>[]{float.class},s.yMin);call(y,"setAxisMaximum",new Class<?>[]{float.class},s.yMax);
        if(s.data==null)call(chart,"clear");else call(chart,"setData",new Class<?>[]{Class.forName("com.github.mikephil.charting.data.ChartData",false,loader)},s.data);
        for(Undo undo:state.undo)undo.restore();state.undo.clear();state.original=null;call(chart,"notifyDataSetChanged");chart.invalidate();
    }
    private void revert(Activity a){
        pages.remove(a);for(Fragment f:fragments.values())if(f.activity==a){restoreFragment(f);if(f.root.isAttachedToWindow())try{call(f.target,"initData");}catch(Exception ignored){}}
        for(var entry:titles.entrySet())if(activity(entry.getKey().getContext())==a)try{call(entry.getKey(),"setTitle",new Class<?>[]{CharSequence.class},entry.getValue());}catch(Exception ignored){}
        a.invalidateOptionsMenu();
    }
    private void restoreFragment(Fragment f){
        for(var entry:charts.entrySet())if(contains(f.root,entry.getKey()))try{restoreChart(entry.getKey(),entry.getValue());}catch(Exception e){failure("RESTORE",e);}
        for(View v:f.injected)if(v.getParent() instanceof ViewGroup p)p.removeView(v);f.injected.clear();
        f.views.forEach((v,state)->state.restore(v));f.views.clear();f.header=null;f.cards=null;f.selected=null;
    }
    private void failure(String step,Exception e){Throwable cause=e;while(cause.getCause()!=null)cause=cause.getCause();ProbeLog.info("HEALTH_SYNC_WRIST_NATIVE_"+step+"_FAILED error="+cause.getClass().getSimpleName()+" at="+(cause.getStackTrace().length==0?"unknown":cause.getStackTrace()[0]));}
    @Override public void onActivityDestroyed(Activity a){pages.remove(a);available.remove(a);nightAvailable.remove(a);selectors.remove(a);titles.keySet().removeIf(v->activity(v.getContext())==a);fragments.values().removeIf(f->f.activity==a);models.values().removeIf(f->!fragments.containsKey(f));charts.keySet().removeIf(v->activity(v.getContext())==a);queued.removeIf(v->activity(v.getContext())==a);}
    @Override public void onActivityResumed(Activity a){
        if(!ACTIVITY.equals(a.getClass().getName()))return;
        try{var previous=available.get(a);if(!enabled()||previous!=null&&!Objects.equals(previous.account(),owner.account())){
            revert(a);View selector=selectors.remove(a);if(selector!=null&&selector.getParent() instanceof ViewGroup parent)parent.removeView(selector);available.remove(a);nightAvailable.remove(a);
        }if(enabled())load(a);}catch(Exception e){revert(a);failure("ACCOUNT",e);}
    }
    @Override public void onActivityCreated(Activity a,Bundle b){} @Override public void onActivityStarted(Activity a){} @Override public void onActivityPaused(Activity a){} @Override public void onActivityStopped(Activity a){} @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
    // Lint cannot refine the Looper guard below: only main executes teardown directly;
    // callers on any other thread post it to main and wait for restoration.
    @android.annotation.SuppressLint("ThreadConstraint")
    @androidx.annotation.AnyThread
    @Override public void close(){closed=true;worker.shutdownNow();app.unregisterActivityLifecycleCallbacks(this);main.removeCallbacksAndMessages(null);CountDownLatch done=new CountDownLatch(1);Runnable teardown=()->{try{
        for(Fragment f:fragments.values())restoreFragment(f);
        for(View v:selectors.values())if(v.getParent() instanceof ViewGroup p)p.removeView(v);selectors.clear();
        for(var entry:titles.entrySet())try{call(entry.getKey(),"setTitle",new Class<?>[]{CharSequence.class},entry.getValue());}catch(Exception e){failure("TITLE_RESTORE",e);}titles.clear();
        handles.forEach(XposedInterface.HookHandle::unhook);handles.clear();
        for(Fragment f:fragments.values())if(f.root.isAttachedToWindow()&&!f.activity.isFinishing()&&!f.activity.isDestroyed())try{call(f.target,"initData");f.activity.invalidateOptionsMenu();}catch(Exception e){failure("NATIVE_RELOAD",e);}
        pages.clear();available.clear();nightAvailable.clear();fragments.clear();models.clear();charts.clear();queued.clear();
    }finally{done.countDown();}};if(Looper.myLooper()==Looper.getMainLooper())teardown.run();else{main.post(teardown);try{done.await(2,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}}
}
