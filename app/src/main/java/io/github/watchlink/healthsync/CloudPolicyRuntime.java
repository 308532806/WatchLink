package io.github.watchlink.healthsync;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import java.util.*;
import java.util.concurrent.*;

/** Startup gate defaults closed until the external ledger is loaded. An ordered, same-UID
 * broadcast publishes additions to every live process before native inserts can begin. */
@RequiresApi(34)
public final class CloudPolicyRuntime {
    private static final String ACTION=BuildConfig.APPLICATION_ID+".healthsync.LOCAL_POLICY_V2";
    private static volatile boolean installed;
    private static BroadcastReceiver receiver;
    private static volatile Runnable reload;
    public static void onReload(Runnable action){reload=action;}
    public static void requestLoad(){if(!ready()){Runnable action=reload;if(action!=null)action.run();}}
    public static synchronized void installed(Context app){
        installed=true;if(receiver!=null)return;
        receiver=new BroadcastReceiver(){@Override public void onReceive(Context context,Intent intent){
            if(getSentFromUid()!=android.os.Process.myUid()||!app.getPackageName().equals(getSentFromPackage()))return;
            if(intent.getBooleanExtra("reload",false)){Runnable action=reload;if(action!=null)action.run();return;}
            try{List<CloudPolicy.Range> values=new ArrayList<>();ArrayList<String> rows=intent.getStringArrayListExtra("ranges");if(rows==null||rows.size()>2048)return;
                for(String row:rows){String[] p=row.split("\\t",-1);if(p.length!=6&&p.length!=7)throw new IllegalArgumentException();values.add(new CloudPolicy.Range(new String(android.util.Base64.decode(p[0],0),java.nio.charset.StandardCharsets.UTF_8),p[1],Long.parseLong(p[2]),Long.parseLong(p[3]),Integer.parseInt(p[4]),Integer.parseInt(p[5]),p.length==7?p[6]:""));}
                CloudPolicy.merge(values);
            }catch(Exception invalid){setResultCode(-1);}
        }};app.registerReceiver(receiver,new IntentFilter(ACTION),Context.RECEIVER_NOT_EXPORTED);
    }
    public static boolean ready(){return installed&&CloudPolicy.loaded();}
    public static boolean load(Context app,ClassLoader loader,boolean service)throws Exception {
        try(var store=new CloudPolicyStore(app)){
            // Room's encrypt/account services exist only in SportDaemonService. Never initialize
            // its database factory from the UI process. Keep the UI gate closed until migration.
            if(service){var nativeDb=HostDatabase.ohealth(loader,app);store.migrate(nativeDb);store.finishMigration(nativeDb);}
            else if(!store.migrated()&&(store.hasLegacyExclusions()||!CloudPolicyStartup.canLoad(false,CloudPolicyStore.legacyAbsent(app))))return false;
            synchronized(CloudPolicy.class){List<CloudPolicy.Range> rows=new ArrayList<>(store.read());rows.addAll(CloudPolicy.snapshot());CloudPolicy.replace(rows);}
            // Wake an already running UI once migration is proven, including when sync is disabled.
            if(service)app.sendBroadcast(new Intent(ACTION).setPackage(app.getPackageName()).putExtra("reload",true)
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND),null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
            return true;
        }
    }
    public static void protect(Context app,String account,SyncBatch batch)throws Exception {
        if(!ready())throw new IllegalStateException("CLOUD_GUARD_UNAVAILABLE");List<CloudPolicy.Range> additions=CloudPolicy.imported(account,batch);if(additions.isEmpty())return;
        try(var store=new CloudPolicyStore(app)){store.save(additions);synchronized(CloudPolicy.class){CloudPolicy.replace(store.read());}}
        ArrayList<String> rows=new ArrayList<>();for(var r:additions)rows.add(android.util.Base64.encodeToString(r.account().getBytes(java.nio.charset.StandardCharsets.UTF_8),android.util.Base64.NO_WRAP)+"\t"+r.table()+"\t"+r.from()+"\t"+r.until()+"\t"+r.first()+"\t"+r.last()+"\t"+r.source());
        if(rows.size()>2048)throw new IllegalStateException("CLOUD_POLICY_WINDOW_LIMIT");
        CompletableFuture<Boolean> delivered=new CompletableFuture<>();
        app.sendOrderedBroadcast(new Intent(ACTION).setPackage(app.getPackageName()).putStringArrayListExtra("ranges",rows).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND),null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){delivered.complete(getResultCode()==0);}},new Handler(Looper.getMainLooper()),0,null,null);
        if(!delivered.get(10,TimeUnit.SECONDS))throw new IllegalStateException("CLOUD_POLICY_PUBLISH_FAILED");
    }
    public static synchronized void removed(Context app){installed=false;reload=null;if(receiver!=null){try{app.unregisterReceiver(receiver);}catch(RuntimeException ignored){}receiver=null;}CloudPolicy.reset();}
    private CloudPolicyRuntime(){}
}
