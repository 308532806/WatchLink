package io.github.watchlink.xposed;

import androidx.annotation.RequiresApi;
import android.content.Context;
import android.content.SharedPreferences;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.*;
import java.lang.reflect.Method;
import java.util.*;

/** Preserves native stress semantics. Only HRV aggregate reads can include our HRV-only rows. */
@RequiresApi(34)
final class OHealthHrvBridge implements AutoCloseable {
    static final int READ_IMPORTED_HRV=-1074001;
    static final int READ_IMPORTED_SLEEP_HRV=-1074002;
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final SharedPreferences settings;
    private final List<XposedInterface.HookHandle> handles=new java.util.concurrent.CopyOnWriteArrayList<>();
    private final ThreadLocal<Boolean> hrvRead=ThreadLocal.withInitial(()->false);
    private final ThreadLocal<Boolean> ownSleepRead=ThreadLocal.withInitial(()->false);
    private volatile boolean closed;
    private volatile boolean installing;
    boolean busy(){return installing;}
    OHealthHrvBridge(XposedInterface module,ClassLoader loader,Context app,SharedPreferences settings) {
        this.module=module; this.loader=loader; this.app=app; this.settings=settings;
    }
    private final List<XposedInterface.HookHandle> sqlHandles=new java.util.concurrent.CopyOnWriteArrayList<>();
    private boolean sqlInstalled;
    private volatile Thread policyWorker;
    private final java.util.concurrent.atomic.AtomicBoolean policyWake=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean policyLoading=new java.util.concurrent.atomic.AtomicBoolean();
    private void loadPolicy(boolean ui){
        if(closed||CloudPolicyRuntime.ready()||!policyLoading.compareAndSet(false,true))return;
        policyWake.set(false);
        Thread worker=new Thread(()->{int attempts=0;try{while(!closed){try{
            if(CloudPolicyRuntime.load(app,loader,!ui)){ProbeLog.info("HEALTH_SYNC_CLOUD_GATE_READY process="+(ui?"main":"service"));return;}
        }catch(Throwable deferred){if(attempts==0)ProbeLog.info("HEALTH_SYNC_CLOUD_GATE_WAIT process="+(ui?"main":"service"));}
            long delay=CloudPolicyStartup.retryDelay(++attempts,!ui||HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false));
            if(delay<0)return;try{Thread.sleep(delay);}catch(InterruptedException stop){return;}
        }}finally{policyLoading.set(false);if(policyWake.getAndSet(false))loadPolicy(ui);}},"WatchLink-cloud-policy");worker.setDaemon(true);policyWorker=worker;worker.start();
    }
    void installEarly(boolean ui){try{installSql(OHealthSymbolResolver.cached(app),ui);}catch(Exception e){ProbeLog.info("HEALTH_SYNC_CLOUD_EARLY_DEFERRED error="+e.getClass().getSimpleName());}}
    private synchronized void installSql(Map<String,String> symbols,boolean ui)throws Exception {
        if(sqlInstalled||closed)return;
                String prepares=symbols.get("SqlPrepare");
                if(prepares!=null)for(String ref:prepares.split(";")) {String[] parts=ref.split("#");Class<?> connection=Class.forName(parts[0],false,loader);
                    sqlHandles.add(HealthSyncHooks.hook(module,connection.getDeclaredMethod(parts[1],String.class),"healthsync.sql."+parts[0]).intercept(chain->{
                        if(closed)return chain.proceed();
                        boolean active=io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false);
                        String sql=(String)chain.getArg(0),adapted=HrvQuery.adaptSql(sql,ui&&active&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.HRV,false),ui&&active&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.WRIST,false));
                        adapted=io.github.watchlink.healthsync.CloudPolicy.adaptSql(adapted);
                        return Objects.equals(sql,adapted)?chain.proceed():chain.proceed(new Object[]{adapted});
                    }));
                }
                if(prepares!=null){io.github.watchlink.healthsync.CloudPolicyRuntime.onReload(()->{policyWake.set(true);loadPolicy(ui);});io.github.watchlink.healthsync.CloudPolicyRuntime.installed(app);}
        sqlInstalled=prepares!=null;
    }
    void install(boolean ui) {
        installing=true;
        try {
            if(closed)return;
            Class<?> option=Class.forName("com.heytap.databaseengine.option.DataReadOption",false,loader);
            {
                var info=app.getApplicationInfo(); List<String> sources=new ArrayList<>(); sources.add(info.sourceDir);
                if(info.splitSourceDirs!=null)sources.addAll(List.of(info.splitSourceDirs));
                var symbols=OHealthSymbolResolver.resolve(new ApkSymbolCache(app,"ohealth_ui"),sources.toArray(String[]::new));
                installSql(symbols,ui);
                loadPolicy(ui);
                if(ui) {
                String resolved=symbols.get("HrvRepository"); if(resolved==null)throw new IllegalStateException("HRV_REPOSITORY_UNAVAILABLE");
                String[] symbol=resolved.split("#");
                Method repository=Class.forName(symbol[0],false,loader).getDeclaredMethod(symbol[1],long.class,long.class,int.class,
                        Class.forName("com.heytap.health.hrv.hrv.util.HrvDataType",false,loader));
                handles.add(HealthSyncHooks.hook(module,repository,"healthsync.hrv.repository").intercept(chain->{
                    boolean prior=hrvRead.get(); hrvRead.set(!closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.HRV,false));
                    try{return chain.proceed();}finally{if(prior)hrvRead.set(true);else hrvRead.remove();}
                }));
                handles.add(HealthSyncHooks.hook(module,option.getDeclaredMethod("setDataTable",int.class),"healthsync.hrv.request").intercept(chain->{
                    Object result=chain.proceed();
                    if(!closed&&hrvRead.get()&&(Integer)chain.getArg(0)==1074)
                        HostDatabase.call(chain.getThisObject(),"setReadHealthDataType",new Class<?>[]{int.class},READ_IMPORTED_HRV);
                    return result;
                }));
                }
            }
            if(!ui) {
                Class<?> store=Class.forName("com.heytap.databaseengineservice.store.business.physicalmental.PhysicalMentalStatStore",false,loader);
                var readers=Arrays.stream(store.getDeclaredMethods()).filter(m->m.getReturnType()==List.class
                        && Arrays.equals(m.getParameterTypes(),new Class<?>[]{option})).toList();
                if(readers.size()!=1)throw new IllegalStateException("HRV_STORE_CONTRACT");
                // 6111100's converter passes baseHrv twice and loses avgSleepHrv. Correct only
                // our own account-bound rows; a missing baseline must remain missing.
                handles.add(HealthSyncHooks.hook(module,Arrays.stream(store.getDeclaredMethods()).filter(m->m.getReturnType()==List.class&&Arrays.equals(m.getParameterTypes(),new Class<?>[]{List.class,option})).reduce((a,b)->{throw new IllegalStateException("HRV_CONVERTER_AMBIGUOUS");}).orElseThrow(()->new IllegalStateException("HRV_CONVERTER_MISSING")),"healthsync.hrv.sleep.average").intercept(chain->{
                    Object result=chain.proceed();
                    if(closed||!io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)||!io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.HRV,false)||!(result instanceof List<?> output))return result;
                    String uid=(String)HostDatabase.call(chain.getArg(1),"getSsoid");if(uid==null)return result;Map<String,Integer> averages=new HashMap<>();
                    for(Object row:(List<?>)chain.getArg(0)) {
                        String source=(String)HostDatabase.call(row,"getDataClient");
                        if(source!=null&&source.matches("WatchLink:[0-9a-f]{64}")&&uid.equals(HostDatabase.call(row,"getSsoid"))) {
                            int average=((Number)HostDatabase.call(row,"getAvgSleepHrv")).intValue();
                            if(average>0&&average<=200)averages.put(source+":"+HostDatabase.call(row,"getDate"),average);
                        }
                    }
                    if(!averages.isEmpty())ProbeLog.info("HEALTH_SYNC_HRV_SLEEP_CONVERT count="+averages.size());
                    for(Object row:output)if(uid.equals(HostDatabase.call(row,"getSsoid"))) {
                        Integer avg=averages.get(HostDatabase.call(row,"getDataClient")+":"+HostDatabase.call(row,"getDate"));
                        if(avg!=null)HostDatabase.call(row,"setAvgSleepHrv",new Class<?>[]{int.class},avg);
                    }
                    return result;
                }));
                Class<?> builder=Class.forName("androidx.sqlite.db.SupportSQLiteQueryBuilder",false,loader);
                handles.add(HealthSyncHooks.hook(module,builder.getDeclaredMethod("selection",String.class,Object[].class),"healthsync.hrv.filter").intercept(chain->{
                    if(!closed&&hrvRead.get()&&HrvQuery.FILTER.equals(chain.getArg(0))) {
                        Object[] args=chain.getArgs().toArray(); args[0]=ownSleepRead.get()?HrvQuery.onlyImportedSleep():HrvQuery.includeImports((String)args[0]);
                        ProbeLog.info("HEALTH_SYNC_HRV_QUERY_ADAPTED"); return chain.proceed(args);
                    }
                    return chain.proceed();
                }));
                handles.add(HealthSyncHooks.hook(module,builder.getDeclaredMethod("groupBy",String.class),"healthsync.hrv.sleep.group").intercept(chain->{
                    if(!closed&&hrvRead.get()&&"date".equals(chain.getArg(0)))return chain.proceed(new Object[]{"date, data_client"});
                    return chain.proceed();
                }));
                handles.add(HealthSyncHooks.hook(module,readers.get(0),"healthsync.hrv.store").intercept(chain->{
                    Object request=chain.getArg(0); int marker=((Number)HostDatabase.call(request,"getReadHealthDataType")).intValue();
                    boolean own=marker==READ_IMPORTED_SLEEP_HRV,marked=own||marker==READ_IMPORTED_HRV;
                    boolean prior=hrvRead.get(); hrvRead.set(marked&&!closed&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.ENABLED,false)&&io.github.watchlink.healthsync.HealthSyncConfig.option(settings,HealthSyncConfig.HRV,false));
                    boolean priorOwn=ownSleepRead.get();ownSleepRead.set(own&&hrvRead.get());
                    if(marked)HostDatabase.call(request,"setReadHealthDataType",new Class<?>[]{int.class},0);
                    try{return chain.proceed();}finally{if(prior)hrvRead.set(true);else hrvRead.remove();if(priorOwn)ownSleepRead.set(true);else ownSleepRead.remove();}
                }));
            }
            if(closed){close();return;}
            ProbeLog.info("HEALTH_SYNC_HRV_UI_READY process="+(ui?"main":"daemon"));
        }catch(Exception e){for(var h:handles)h.unhook();handles.clear();Throwable cause=e;while(cause.getCause()!=null)cause=cause.getCause();ProbeLog.info("HEALTH_SYNC_HRV_UI_UNAVAILABLE error="+cause.getClass().getSimpleName()+" site="+(cause.getStackTrace().length>0?cause.getStackTrace()[0].getMethodName():"unknown"));}
        finally{installing=false;if(closed)close();}
    }
    @Override public void close(){closed=true;if(policyWorker!=null)policyWorker.interrupt();io.github.watchlink.healthsync.CloudPolicyRuntime.removed(app);for(var h:sqlHandles)h.unhook();sqlHandles.clear();for(var h:handles)h.unhook();handles.clear();hrvRead.remove();ownSleepRead.remove();}
}
