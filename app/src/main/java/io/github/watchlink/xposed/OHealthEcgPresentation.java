package io.github.watchlink.xposed;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.EcgRecord;
import io.github.watchlink.healthsync.EcgSourceResult;
import io.github.watchlink.healthsync.HostDatabase;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Main-process UI only: native ECG rows show verified Huawei results, never expert-service state. */
@RequiresApi(34)
final class OHealthEcgPresentation implements AutoCloseable {
    interface Reader { EcgRecord read(long time,String account,Set<String> ids)throws Exception; }
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final OHealthUiBridge owner;
    private final BooleanSupplier enabled;
    private final Executor worker;
    private final Reader reader;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<XposedInterface.HookHandle> hooks=new ArrayList<>();
    // Access only on main. No row/model is mutated, including when native adapters recycle views.
    private final Map<View,Snapshot> original=new WeakHashMap<>();
    private final Map<View,Object> bindings=new WeakHashMap<>();
    private final Map<View,Long> homeTimes=new WeakHashMap<>();
    private volatile boolean closed,ready;
    private boolean earlyInstalled;
    private String homeTitle;
    private record Snapshot(int visibility,int height,int minHeight,boolean clickable,CharSequence text) {
        Snapshot(View v){this(v.getVisibility(),v.getLayoutParams()==null?Integer.MIN_VALUE:v.getLayoutParams().height,v.getMinimumHeight(),v.isClickable(),v instanceof TextView t?t.getText():null);}
        void restore(View v){v.setVisibility(visibility);v.setMinimumHeight(minHeight);v.setClickable(clickable);if(text!=null&&v instanceof TextView t)t.setText(text);if(height!=Integer.MIN_VALUE&&v.getLayoutParams()!=null){v.getLayoutParams().height=height;v.requestLayout();}}
    }
    OHealthEcgPresentation(XposedInterface module,ClassLoader loader,Context app,OHealthUiBridge owner,BooleanSupplier enabled,Executor worker,Reader reader){
        this.module=module;this.loader=loader;this.app=app;this.owner=owner;this.enabled=enabled;this.worker=worker;this.reader=reader;
    }
    private boolean active(){return !closed&&enabled.getAsBoolean();}
    // Capture the first native card render before the background DEX scan finishes.
    // Native card ordering is setDataModel -> setDataContent -> setDataNoticeToTime.
    void installEarly()throws Exception {
        if(earlyInstalled||closed)return;earlyInstalled=true;
        int title=app.getResources().getIdentifier("health_ecg_title","string",app.getPackageName());
        if(title==0)throw new IllegalStateException("ECG_TITLE_RESOURCE");homeTitle=app.getString(title);
        Class<?> common=type("com.heytap.health.main.card.common.HealthCommonCardView");
        hooks.add(HealthSyncHooks.hook(module,common.getDeclaredMethod("setDataModel",String.class),"healthsync.ecg.home.reset").intercept(chain->{
            View root=(View)chain.getThisObject();homeTimes.remove(root);restore(root);return chain.proceed();
        }));
        hooks.add(HealthSyncHooks.hook(module,common.getDeclaredMethod("setDataNoticeToTime",long.class),"healthsync.ecg.home.time").intercept(chain->{
            Object result=chain.proceed();View root=(View)chain.getThisObject();
            if(active()&&homeTitle.equals(HostDatabase.call(root,"getTitle"))){
                long time=((Number)chain.getArg(0)).longValue();homeTimes.put(root,time);
                if(ready)request(root,time,Set.of(),decoded->text(root,"tv_content",EcgSourceResult.label(decoded.sourceResult())));
            }
            return result;
        }));
    }
    void install(Map<String,String> symbols)throws Exception {
        installEarly();
        for(String key:OHealthEcgSymbols.KEYS)if(!symbols.containsKey(key))throw new IllegalStateException("ECG_PRESENTATION_SYMBOLS");
        Class<?> holder=type("com.heytap.sporthealth.blib.adapter.holder.JViewHolder"),click=type("com.heytap.sporthealth.blib.adapter.face.OnViewClickListener");
        Field itemView=type("androidx.recyclerview.widget.RecyclerView$ViewHolder").getField("itemView");
        // Both OPPO expert services and OPPO algorithm service promotion are in these headers.
        for(String key:List.of("EcgRecordsHeader","EcgExpertHeader")){
            Method bind=type(symbols.get(key)).getDeclaredMethod("onBindViewHolder",holder,int.class,List.class,click);
            hooks.add(HealthSyncHooks.hook(module,bind,"healthsync.ecg.header."+key).intercept(chain->{
                View root=(View)itemView.get(chain.getArg(0));restore(root);Object result=chain.proceed();if(active())collapse(root);return result;
            }));
        }
        Class<?> row=type(symbols.get("EcgRecordRow"));
        Field time=uniqueField(row,long.class);List<Field> strings=new ArrayList<>();
        for(Field f:row.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.getType()==String.class){f.setAccessible(true);strings.add(f);}
        hooks.add(HealthSyncHooks.hook(module,row.getDeclaredMethod("onBindViewHolder",holder,int.class,List.class,click),"healthsync.ecg.result.row").intercept(chain->{
            View root=(View)itemView.get(chain.getArg(0));restore(root);Object result=chain.proceed();if(!active())return result;
            long timestamp=time.getLong(chain.getThisObject());Set<String> ids=new HashSet<>();
            for(Field f:strings){Object v=f.get(chain.getThisObject());if(v instanceof String s&&!s.isBlank())ids.add(s);}
            request(root,timestamp,ids,decoded->text(root,"item_ecg_record_expert_state",EcgSourceResult.label(decoded.sourceResult())));return result;
        }));
        Class<?> home=type(symbols.get("EcgHomeCard"));Field record=uniqueField(home,type("com.heytap.databaseengine.model.ECGRecord"));
        hooks.add(HealthSyncHooks.hook(module,home.getDeclaredMethod(symbols.get("HomeBaseCardBind"),type("androidx.recyclerview.widget.RecyclerView$ViewHolder"),int.class,Context.class),"healthsync.ecg.result.home").intercept(chain->{
            Object result=chain.proceed();View root=owner.commonCard(chain.getThisObject());Object value=record.get(chain.getThisObject());
            if(root!=null&&active()&&owned(value))requestModel(root,value,decoded->text(root,"tv_content",EcgSourceResult.label(decoded.sourceResult())));return result;
        }));
        String[] service=symbols.get("EcgServiceBind").split("#");
        hooks.add(HealthSyncHooks.hook(module,type(service[0]).getDeclaredMethod(service[1],record.getType()),"healthsync.ecg.result.detail").intercept(chain->{
            View root=(View)chain.getThisObject();restore(root);Object result=chain.proceed();if(!active())return result;
            hide(root.findViewById(id("ecg_expert_layout")));Object value=chain.getArg(0);
            if(owned(value)){
                detail(root,"分析结果");
                requestModel(root,value,decoded->detail(root,EcgSourceResult.label(decoded.sourceResult())));
            }
            return result;
        }));
        // ECG overview adds this expert-service footer as a RecyclerView decoration, not a View.
        Class<?> footer=type("com.heytap.health.operation.ecg.weiget.BottomTipDecoration");
        hooks.add(HealthSyncHooks.hook(module,footer.getDeclaredMethod("onDrawOver",android.graphics.Canvas.class,type("androidx.recyclerview.widget.RecyclerView"),type("androidx.recyclerview.widget.RecyclerView$State")),"healthsync.ecg.expert.footer").intercept(chain->active()?null:chain.proceed()));
        ready=true;
        main.post(()->{if(!active())return;for(var e:new ArrayList<>(homeTimes.entrySet()))try{
            View root=e.getKey();if(alive(root)&&homeTitle.equals(HostDatabase.call(root,"getTitle")))request(root,e.getValue(),Set.of(),decoded->text(root,"tv_content",EcgSourceResult.label(decoded.sourceResult())));
        }catch(Exception error){failed(error);}});
        ProbeLog.info("HEALTH_SYNC_ECG_RESULTS_READY");
    }
    private boolean owned(Object row)throws Exception {
        if(row==null)return false;Object source=HostDatabase.call(row,"getDeviceUniqueId"),uid=HostDatabase.call(row,"getSsoid");
        return source instanceof String s&&s.matches("WatchLink:[0-9a-f]{64}")&&uid instanceof String u&&!u.isBlank()&&u.equals(owner.account());
    }
    private void requestModel(View root,Object row,Consumer<EcgRecord> apply)throws Exception {
        Object id=HostDatabase.call(row,"getClientDataId");if(!(id instanceof String recordId)||recordId.isBlank())return;
        request(root,((Number)HostDatabase.call(row,"getStartTimestamp")).longValue(),Set.of(recordId),apply);
    }
    private void request(View root,long timestamp,Set<String> ids,Consumer<EcgRecord> apply)throws Exception {
        String account=owner.account();if(account==null||account.isBlank())return;
        Object token=new Object();bindings.put(root,token);
        try{worker.execute(()->{
            try{if(closed)return;EcgRecord result=reader.read(timestamp,account,ids);if(result==null||closed)return;
                main.post(()->{try{if(active()&&alive(root)&&bindings.get(root)==token&&account.equals(owner.account()))apply.accept(result);}catch(Exception e){failed(e);}});
            }catch(Exception e){failed(e);}
        });}catch(RejectedExecutionException e){if(!closed)failed(e);}
    }
    void decorate(Activity activity,EcgRecord record){
        if(!active())return;
        hide(activity.findViewById(id("tv_ecg_detail_note")));
        View container=activity.findViewById(id("ecg_service_container"));if(container!=null)detail(container,EcgSourceResult.label(record.sourceResult()));
    }
    private void detail(View root,String result){
        hide(root.findViewById(id("ecg_expert_layout")));
        hide(root.findViewById(id("ecg_persion_state_layout")));
        View analysis=root.findViewById(id("ecg_service_sffx"));if(analysis==null)return;
        // Reuse the native icon/title row; its Group hides the purchase/action button and description.
        hide(analysis.findViewById(id("group_state")));hide(analysis.findViewById(id("bt_ecg_add")));hide(analysis.findViewById(id("fit_tv_edit")));
        text(analysis,"fit_tv_title",result);save(analysis);analysis.setClickable(false);
    }
    private void text(View root,String name,String value){View v=root.findViewById(id(name));if(v instanceof TextView t){save(t);t.setText(value);}}
    private void save(View view){if(view!=null)original.computeIfAbsent(view,Snapshot::new);}
    private void hide(View view){if(view!=null){save(view);view.setVisibility(View.GONE);}}
    private void collapse(View view){save(view);view.setVisibility(View.GONE);view.setMinimumHeight(0);if(view.getLayoutParams()!=null){view.getLayoutParams().height=0;view.requestLayout();}}
    private void restore(View root){
        bindings.remove(root);Snapshot snapshot=original.remove(root);if(snapshot!=null)snapshot.restore(root);
        if(root instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)restore(group.getChildAt(i));
    }
    private static boolean alive(View root){
        Context context=root.getContext();
        for(int i=0;i<8&&context instanceof ContextWrapper;i++){
            if(context instanceof Activity activity)return !activity.isFinishing()&&!activity.isDestroyed();
            context=((ContextWrapper)context).getBaseContext();
        }
        return true;
    }
    void restoreIfDisabled(){if(!active())restoreAll();}
    private void restoreAll(){homeTimes.clear();bindings.clear();for(var e:new ArrayList<>(original.entrySet()))e.getValue().restore(e.getKey());original.clear();}
    private int id(String name){return app.getResources().getIdentifier(name,"id",app.getPackageName());}
    private Class<?> type(String name)throws ClassNotFoundException{return Class.forName(name,false,loader);}
    private static Field uniqueField(Class<?> type,Class<?> value){
        List<Field> fields=new ArrayList<>();for(Field f:type.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.getType()==value)fields.add(f);
        if(fields.size()!=1)throw new IllegalStateException("ECG_FIELD_CONTRACT");Field f=fields.get(0);f.setAccessible(true);return f;
    }
    private void failed(Exception e){ProbeLog.info("HEALTH_SYNC_ECG_RESULT_FAILED error="+e.getClass().getSimpleName());}
    @Override public void close(){closed=true;hooks.forEach(XposedInterface.HookHandle::unhook);hooks.clear();main.removeCallbacksAndMessages(null);main.post(this::restoreAll);}
}
