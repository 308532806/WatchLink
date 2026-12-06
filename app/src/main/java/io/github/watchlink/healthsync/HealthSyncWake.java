package io.github.watchlink.healthsync;
import android.app.BroadcastOptions;
import android.content.*;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
/** Signals only already-running receivers; it cannot launch either app or the module. */
@RequiresApi(34)
public final class HealthSyncWake {
 public static final String ACTION=BuildConfig.APPLICATION_ID+".healthsync.DATA_CHANGED_V1";
 public static void send(Context app){send(app, false);}
 public static void send(Context app, boolean userRefresh){if(!HealthSyncConfig.installed(app))return;app.sendBroadcast(new Intent(ACTION).putExtra("userRefresh", userRefresh).setPackage(HealthSyncConfig.OHEALTH).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND),null,BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());}
 private HealthSyncWake(){}
}
