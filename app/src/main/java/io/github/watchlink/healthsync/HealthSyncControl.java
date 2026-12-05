package io.github.watchlink.healthsync;

import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import io.github.watchlink.BuildConfig;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class HealthSyncControl {
    public static final String ACTION = BuildConfig.APPLICATION_ID + ".healthsync.CONTROL_V1";
    public static void request(Context app, String target, String command, Consumer<String> result) {
        if (android.os.Build.VERSION.SDK_INT < 34) { result.accept("健康同步需要 Android 14 或更高版本"); return; }
        Handler main = new Handler(Looper.getMainLooper());
        AtomicBoolean finished = new AtomicBoolean();
        int uid;
        try { uid = app.getPackageManager().getApplicationInfo(target, 0).uid; }
        catch (Exception absent) { result.accept("未安装目标应用"); return; }
        Binder callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != 1 || Binder.getCallingUid() != uid || data.dataSize()>65536 || finished.get()) return false;
                String status = data.readString(); data.enforceNoDataAvail();
                if (finished.compareAndSet(false, true)) main.post(() -> result.accept(status));
                return true;
            }
        };
        Bundle extras = new Bundle();
        extras.putBinder("reply", callback);
        extras.putString("command", command);
        app.sendBroadcast(new Intent(ACTION).setPackage(target)
                        .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY).putExtras(extras), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        main.postDelayed(() -> {
            if (finished.compareAndSet(false, true)) result.accept("宿主未响应，请确认作用域并打开目标应用");
        }, "probe".equals(command) ? 90000 : 600000);
    }
    private HealthSyncControl() {}
}
