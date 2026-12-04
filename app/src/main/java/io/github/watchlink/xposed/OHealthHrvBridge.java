package io.github.watchlink.xposed;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.libxposed.api.XposedInterface;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.*;
import java.lang.reflect.Method;
import java.util.*;

/** Preserves native stress semantics. Only HRV aggregate reads can include our HRV-only rows. */
final class OHealthHrvBridge implements AutoCloseable {
    private static final int READ_IMPORTED_HRV=-1074001;
    private final XposedInterface module;
    private final ClassLoader loader;
    private final Context app;
    private final SharedPreferences settings;
    private final List<XposedInterface.HookHandle> handles=new java.util.concurrent.CopyOnWriteArrayList<>();
    private final ThreadLocal<Boolean> hrvRead=ThreadLocal.withInitial(()->false);
    private volatile boolean closed;
    OHealthHrvBridge(XposedInterface module,ClassLoader loader,Context app,SharedPreferences settings) {
        this.module=module; this.loader=loader; this.app=app; this.settings=settings;
    }
    void install(boolean ui) {
        try {
            if(closed||app.getPackageManager().getPackageInfo(app.getPackageName(),0).getLongVersionCode()!=6111100L)return;
            Class<?> option=Class.forName("com.heytap.databaseengine.option.DataReadOption",false,loader);
            if(ui) {
                var info=app.getApplicationInfo(); List<String> sources=new ArrayList<>(); sources.add(info.sourceDir);
                if(info.splitSourceDirs!=null)sources.addAll(List.of(info.splitSourceDirs));
                var symbols=OHealthSymbolResolver.resolve(new ApkSymbolCache(app,"ohealth_ui"),sources.toArray(String[]::new));
                String resolved=symbols.get("HrvRepository"); if(resolved==null)throw new IllegalStateException("HRV_REPOSITORY_UNAVAILABLE");
                String[] symbol=resolved.split("#");
                Method repository=Class.forName(symbol[0],false,loader).getDeclaredMethod(symbol[1],long.class,long.class,int.class,
                        Class.forName("com.heytap.health.hrv.hrv.util.HrvDataType",false,loader));
                handles.add(module.hook(repository).setId("healthsync.hrv.repository").intercept(chain->{
                    boolean prior=hrvRead.get(); hrvRead.set(!closed&&settings.getBoolean(HealthSyncConfig.HRV,false));
                    try{return chain.proceed();}finally{if(prior)hrvRead.set(true);else hrvRead.remove();}
                }));
                handles.add(module.hook(option.getDeclaredMethod("setDataTable",int.class)).setId("healthsync.hrv.request").intercept(chain->{
                    Object result=chain.proceed();
                    if(!closed&&hrvRead.get()&&(Integer)chain.getArg(0)==1074)
                        HostDatabase.call(chain.getThisObject(),"setReadHealthDataType",new Class<?>[]{int.class},READ_IMPORTED_HRV);
                    return result;
                }));
            } else {
                Class<?> store=Class.forName("com.heytap.databaseengineservice.store.business.physicalmental.PhysicalMentalStatStore",false,loader);
                var readers=Arrays.stream(store.getDeclaredMethods()).filter(m->m.getReturnType()==List.class
                        && Arrays.equals(m.getParameterTypes(),new Class<?>[]{option})).toList();
                if(readers.size()!=1)throw new IllegalStateException("HRV_STORE_CONTRACT");
                Class<?> builder=Class.forName("androidx.sqlite.db.SupportSQLiteQueryBuilder",false,loader);
                handles.add(module.hook(builder.getDeclaredMethod("selection",String.class,Object[].class)).setId("healthsync.hrv.filter").intercept(chain->{
                    if(!closed&&hrvRead.get()&&HrvQuery.FILTER.equals(chain.getArg(0))) {
                        Object[] args=chain.getArgs().toArray(); args[0]=HrvQuery.includeImports((String)args[0]);
                        ProbeLog.info("HEALTH_SYNC_HRV_QUERY_ADAPTED"); return chain.proceed(args);
                    }
                    return chain.proceed();
                }));
                handles.add(module.hook(readers.get(0)).setId("healthsync.hrv.store").intercept(chain->{
                    Object request=chain.getArg(0); boolean marked=((Number)HostDatabase.call(request,"getReadHealthDataType")).intValue()==READ_IMPORTED_HRV;
                    boolean prior=hrvRead.get(); hrvRead.set(marked&&!closed&&settings.getBoolean(HealthSyncConfig.HRV,false));
                    if(marked)HostDatabase.call(request,"setReadHealthDataType",new Class<?>[]{int.class},0);
                    try{return chain.proceed();}finally{if(prior)hrvRead.set(true);else hrvRead.remove();}
                }));
            }
            if(closed){close();return;}
            ProbeLog.info("HEALTH_SYNC_HRV_UI_READY process="+(ui?"main":"daemon"));
        }catch(Exception e){for(var h:handles)h.unhook();handles.clear();ProbeLog.info("HEALTH_SYNC_HRV_UI_UNAVAILABLE error="+e.getClass().getSimpleName());}
    }
    @Override public void close(){closed=true;for(var h:handles)h.unhook();handles.clear();hrvRead.remove();}
}
