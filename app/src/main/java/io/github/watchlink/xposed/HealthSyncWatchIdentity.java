package io.github.watchlink.xposed;

import androidx.annotation.RequiresApi;
import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.healthsync.HealthSyncConfig;
import io.github.watchlink.healthsync.HostDatabase;
import java.util.*;
import java.util.concurrent.*;

/** Current active route comes from PhoneService, including temporarily disconnected wearables. */
@RequiresApi(34)
final class HealthSyncWatchIdentity implements AutoCloseable {
    private static final String ACTION=BuildConfig.APPLICATION_ID+".healthsync.WATCH_ID_V1";
    private final Context app;
    private final ClassLoader loader;
    private final ScheduledThreadPoolExecutor worker=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"WatchLink-watch-identity");t.setDaemon(true);return t;});
    private BroadcastReceiver receiver;
    private volatile boolean closed;
    private HealthSymbolResolver.Symbols cachedSymbols;
    HealthSyncWatchIdentity(Context app,ClassLoader loader) { this.app=app; this.loader=loader;
        worker.setKeepAliveTime(15,TimeUnit.SECONDS); worker.allowCoreThreadTimeOut(true); }
    void install() {
        receiver=new BroadcastReceiver() {
            @Override public void onReceive(Context context,Intent intent) {
                if(closed||getSentFromUid()!=android.os.Process.myUid()||!HealthSyncConfig.HUAWEI.equals(getSentFromPackage())) return;
                IBinder reply=intent.getExtras()==null?null:intent.getExtras().getBinder("reply");
                String nonce=intent.getStringExtra("nonce");
                if(reply==null||nonce==null||nonce.length()!=36) return;
                worker.execute(()-> {
                    String mac="";
                    try { mac=read(); } catch(Exception ignored) {}
                    Parcel p=Parcel.obtain();
                    try { if(closed)return; p.writeString(nonce); p.writeString(mac); reply.transact(1,p,null,IBinder.FLAG_ONEWAY); }
                    catch(Exception ignored) {} finally { p.recycle(); }
                });
            }
        };
        app.registerReceiver(receiver,new IntentFilter(ACTION),Context.RECEIVER_NOT_EXPORTED);
    }
    private String read() throws Exception {
        var info=app.getApplicationInfo(); List<String> sources=new ArrayList<>(); sources.add(info.sourceDir);
        if(info.splitSourceDirs!=null) sources.addAll(List.of(info.splitSourceDirs));
        var symbols=cachedSymbols;
        if(symbols==null){symbols=HealthSymbolResolver.resolve(null,new ApkSymbolCache(app,"health_sync"),sources.toArray(String[]::new));cachedSymbols=symbols;}
        if(symbols==null) throw new IllegalStateException("WATCH_SYMBOLS_UNAVAILABLE");
        Class<?> api=Class.forName("com.huawei.health.devicemgr.api.DeviceMgrApi",false,loader);
        Class<?> proxy=Class.forName("com.huawei.haf.bundle.AppBundlePluginProxy",false,loader);
        var factory=HealthReminderCatalog.factory(proxy,api,Class.forName(symbols.deviceCatalogClass(),false,loader));
        Class<?> mode=Class.forName("com.huawei.health.devicemgr.api.constant.HwGetDevicesMode",false,loader);
        Class<?> parameter=Class.forName("com.huawei.health.devicemgr.business.entity.HwGetDevicesParameter",false,loader);
        List<?> devices=(List<?>)api.getMethod("getDeviceList",mode,parameter,String.class)
                .invoke(factory.invoke(null),mode.getField("ACTIVE_MAIN_DEVICES").get(null),null,"ExternalPhoneService");
        if(devices==null||devices.size()!=1) throw new IllegalStateException("WATCH_NOT_UNIQUE_OR_DISCONNECTED");
        return (String)HostDatabase.call(devices.get(0),"getDeviceIdentify");
    }
    static String request(Context app) throws Exception {
        CompletableFuture<String> result=new CompletableFuture<>(); String nonce=UUID.randomUUID().toString();
        int uid=android.os.Process.myUid(); long deadline=SystemClock.elapsedRealtime()+30000;
        Binder reply=new Binder() {
            @Override protected boolean onTransact(int code,Parcel data,Parcel response,int flags) {
                if(code!=1||Binder.getCallingUid()!=uid||result.isDone()||SystemClock.elapsedRealtime()>deadline||data.dataSize()>256) return false;
                if(!nonce.equals(data.readString())) return false;
                String mac=data.readString(); data.enforceNoDataAvail();
                result.complete(mac); return true;
            }
        };
        Bundle extras=new Bundle(); extras.putBinder("reply",reply); extras.putString("nonce",nonce);
        app.sendBroadcast(new Intent(ACTION).setPackage(HealthSyncConfig.HUAWEI).putExtras(extras)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND),null,BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        try { return result.get(30,TimeUnit.SECONDS); } finally { result.cancel(false); }
    }
    @Override public void close() { closed=true; if(receiver!=null) try{app.unregisterReceiver(receiver);}catch(RuntimeException ignored){} worker.shutdownNow(); }
}
