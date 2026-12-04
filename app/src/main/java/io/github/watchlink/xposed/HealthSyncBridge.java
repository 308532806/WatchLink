package io.github.watchlink.xposed;

import androidx.annotation.RequiresApi;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.IBinder;
import android.os.Parcel;
import io.github.libxposed.api.XposedModule;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.healthsync.HealthSyncConfig;
import io.github.watchlink.healthsync.HealthSyncControl;
import io.github.watchlink.healthsync.HostDatabase;
import io.github.watchlink.healthsync.HuaweiHealthReader;
import io.github.watchlink.healthsync.SyncBatch;
import io.github.watchlink.healthsync.SleepTimeline;
import io.github.watchlink.healthsync.HealthSyncTransport;
import io.github.watchlink.healthsync.OHealthWriter;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Host-owned lifecycle. All database work runs outside hook/receiver callbacks. */
@RequiresApi(34)
final class HealthSyncBridge implements AutoCloseable {
    private final Context app;
    private final ClassLoader loader;
    private final SharedPreferences settings;
    private final boolean huawei;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, task -> {
        Thread t = new Thread(task, "WatchLink-health-sync"); t.setDaemon(true); return t;
    });
    private final AtomicBoolean working = new AtomicBoolean();
    private volatile boolean closed;
    private BroadcastReceiver receiver;

    HealthSyncBridge(XposedModule module, Context app, ClassLoader loader, SharedPreferences settings) {
        this.app = app; this.loader = loader; this.settings = settings;
        huawei = HealthSyncConfig.HUAWEI.equals(app.getPackageName());
        worker.setKeepAliveTime(15, TimeUnit.SECONDS);
        worker.allowCoreThreadTimeOut(true);
        worker.setRemoveOnCancelPolicy(true);
    }

    void install() {
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (closed) return;
                boolean pull = huawei && HealthSyncTransport.PULL.equals(intent.getAction());
                if (pull ? !trustedPackage(getSentFromUid(),getSentFromPackage(),HealthSyncConfig.OHEALTH)
                        : !HealthSyncControl.ACTION.equals(intent.getAction()) || !trusted(getSentFromUid(), getSentFromPackage())) return;
                IBinder reply = intent.getExtras() == null ? null : intent.getExtras().getBinder("reply");
                if (reply==null) return;
                if (!working.compareAndSet(false, true)) { if(!pull) reply(reply,"同步正在进行，请稍后查看"); return; }
                worker.execute(() -> {
                    String status;
                    try {
                        if (pull) {
                            int mask=HealthSyncConfig.mask(settings)&intent.getIntExtra("mask",0);
                            if(mask==0) throw new IllegalStateException("SYNC_DISABLED");
                            SyncBatch batch=new HuaweiHealthReader(app,loader).read(primaryMac(),mask);
                            if((HealthSyncConfig.mask(settings)&mask)!=mask) throw new IllegalStateException("SYNC_DISABLED");
                            HealthSyncTransport.send(reply,intent.getStringExtra("nonce"),batch);
                            return;
                        } else if ("probe".equals(intent.getStringExtra("command"))) {
                            inspect();
                            if (huawei) {
                                SyncBatch batch = new HuaweiHealthReader(app, loader).read(primaryMac(), 126|(1<<30)|(1<<HealthSyncConfig.WORKOUT_BIT));
                                int nights = SleepTimeline.normalize(batch.records()).size();
                                ProbeLog.info("HEALTH_SYNC_SOURCE_OK records=" + batch.records().size() + " sessions=" + nights);
                                status = "读取成功：" + batch.records().size() + " 条记录，" + nights + " 段睡眠";
                            } else { new OHealthWriter(app,loader,()->true).accountToken(); status = "OPPO 数据库与账号已就绪"; }
                        } else if (!huawei && ("sync".equals(intent.getStringExtra("command")) || "single".equals(intent.getStringExtra("command")))) {
                            status=sync("single".equals(intent.getStringExtra("command")));
                        } else if (!huawei && "status".equals(intent.getStringExtra("command"))) {
                            status=app.getSharedPreferences("watchlink_health_sync_status_v1",Context.MODE_PRIVATE).getString("status","尚未同步");
                        } else status="COMMAND_NOT_AVAILABLE";
                    } catch (Throwable e) {
                        status = failure(e);
                        if(pull) { HealthSyncTransport.fail(reply,intent.getStringExtra("nonce")); return; }
                        ProbeLog.info("HEALTH_SYNC_PROBE_FAILED source=" + (huawei ? "HUAWEI" : "OHEALTH")
                                + " error=" + e.getClass().getSimpleName());
                    } finally { working.set(false); }
                    reply(reply,status);
                });
            }
        };
        IntentFilter filter=new IntentFilter(HealthSyncControl.ACTION);
        if(huawei) filter.addAction(HealthSyncTransport.PULL);
        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        if(!huawei) worker.scheduleWithFixedDelay(()-> {
            if(closed||HealthSyncConfig.mask(settings)==0||!working.compareAndSet(false,true)) return;
            try { sync(false); } catch(Exception e) { saveStatus(failure(e)); } finally { working.set(false); }
        },60,15*60,TimeUnit.SECONDS);
        ProbeLog.info("HEALTH_SYNC_READY source=" + (huawei ? "HUAWEI" : "OHEALTH"));
    }

    private String sync(boolean single) throws Exception {
        int mask=HealthSyncConfig.mask(settings);
        if(single) mask&=1<<io.github.watchlink.healthsync.SyncRecord.HEART;
        if(mask==0) throw new IllegalStateException("SYNC_DISABLED");
        final int requested=mask;
        OHealthWriter writer=new OHealthWriter(app,loader,()->!closed&&(HealthSyncConfig.mask(settings)&requested)==requested);
        SyncBatch batch=HealthSyncTransport.pull(app,requested);
        String status=writer.write(batch,single); saveStatus(status); return status;
    }
    private void saveStatus(String status) {
        app.getSharedPreferences("watchlink_health_sync_status_v1",Context.MODE_PRIVATE).edit()
                .putString("status",status).putLong("at",System.currentTimeMillis()).apply();
    }
    private static void reply(IBinder target,String status) {
        Parcel p=Parcel.obtain();
        try { p.writeString(status); target.transact(1,p,null,IBinder.FLAG_ONEWAY); }
        catch(Exception ignored) {} finally { p.recycle(); }
    }

    private String primaryMac() throws Exception { return HealthSyncWatchIdentity.request(app); }

    private static String failure(Throwable e) {
        while ((e instanceof java.lang.reflect.InvocationTargetException || e instanceof java.util.concurrent.ExecutionException) && e.getCause() != null) e = e.getCause();
        String message = e.getMessage();
        String code = message != null && message.matches("[A-Z_]{3,80}") ? message : e.getClass().getSimpleName();
        String site=java.util.Arrays.stream(e.getStackTrace()).filter(f->f.getClassName().startsWith("io.github.watchlink.")).findFirst().map(Object::toString).orElse("host");
        ProbeLog.info("HEALTH_SYNC_FAILED code=" + code + " at=" + site);
        return "检查失败：" + code;
    }

    private boolean trusted(int uid, String pkg) {
        return trustedPackage(uid,pkg,BuildConfig.APPLICATION_ID);
    }
    private boolean trustedPackage(int uid,String pkg,String expected) {
        if (!expected.equals(pkg)) return false;
        try { return uid == app.getPackageManager().getApplicationInfo(pkg, 0).uid; }
        catch (Exception absent) { return false; }
    }

    private void inspect() throws Exception {
        HostDatabase db = huawei ? HostDatabase.huawei(loader) : HostDatabase.ohealth(loader, app);
        String[] tables = huawei ? new String[]{"hihealth_device", "hihealth_dataclient", "hihealth_user",
                "sample_point", "sample_point_health", "sample_point_health_stress", "sample_session_core",
                "sample_sequence", "hihealth_stat_day"}
                : new String[]{"DBHeartRate", "DBBloodOxygenSaturation", "DBStressTable", "DBSportDataStat",
                "DBSleepTable", "DBSleepDataStatTable", "DBBreathRate", "DBSleepDayStat", "DBSleepIndex"};
        for (String table : tables) {
            StringBuilder columns = new StringBuilder();
            try (Cursor c = db.query("PRAGMA table_info(" + table + ")")) {
                while (c.moveToNext()) columns.append(c.getString(1)).append(':').append(c.getString(2)).append(',');
            }
            ProbeLog.info("HEALTH_SYNC_SCHEMA table=" + table + " columns=" + columns);
            if (huawei && table.startsWith("sample_")) {
                try (Cursor c = db.query("SELECT type_id,COUNT(*) FROM " + table
                        + " WHERE start_time>=? GROUP BY type_id", Long.toString(System.currentTimeMillis() - 7L*86400000))) {
                    while (c.moveToNext()) ProbeLog.info("HEALTH_SYNC_TYPES table=" + table
                            + " type=" + c.getInt(0) + " count=" + c.getLong(1));
                }
            }
        }
    }

    boolean busy() { return working.get(); }
    @Override public void close() {
        closed = true;
        if (receiver != null) try { app.unregisterReceiver(receiver); } catch (RuntimeException ignored) {}
        worker.shutdownNow();
    }
}
