package io.github.watchlink.healthsync;

import java.util.List;

/** Separate opt-in switches. No health data is stored in module preferences. */
public final class HealthSyncConfig {
    public static boolean option(android.content.SharedPreferences settings,String key,boolean fallback){return settings!=null&&settings.getBoolean(key,fallback);}
    public static final String HUAWEI = "com.huawei.health";
    public static final String OHEALTH = "com.heytap.health";
    public static final String ENABLED = "health_sync_enabled";
    public static final String ACTIVITY = "health_sync_activity";
    public static final String HEART = "health_sync_heart";
    public static final String OXYGEN = "health_sync_oxygen";
    public static final String STRESS = "health_sync_stress";
    public static final String SLEEP = "health_sync_sleep";
    public static final String HRV = "health_sync_hrv";
    public static final String WORKOUT = "health_sync_workout";
    public static final String WRIST = "health_sync_wrist";
    public static final String DEVICE = "health_sync_device";
    public static final String NATIVE_PANEL = "health_sync_native_panel";
    public static final String CLOUD = "health_sync_cloud";
    public static final String ECG = "health_sync_ecg";
    public static final int ECG_BIT = 16;
    public static final String SCALE = "health_sync_scale";
    public static final int SCALE_BIT = 10;
    public static final int WORKOUT_BIT = 9;
    public static final List<String> KEYS = List.of(ENABLED, ACTIVITY, HEART, OXYGEN, STRESS, SLEEP, WORKOUT, HRV, SCALE, WRIST, ECG, DEVICE, CLOUD, NATIVE_PANEL);
    public static boolean installed(android.content.Context context) {
        try { return context.getPackageManager().getApplicationInfo(OHEALTH, 0).enabled; }
        catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) { return false; }
    }
    public static int mask(android.content.Context context, android.content.SharedPreferences prefs) {
        return installed(context) ? mask(prefs) : 0;
    }
    public static int mask(android.content.SharedPreferences prefs) {
        if (prefs == null || !prefs.getBoolean(ENABLED, false)) return 0;
        int mask=0;
        for (int i=1;i<=5;i++) if(prefs.getBoolean(KEYS.get(i),false)) mask|=1<<i;
        if ((mask & (1<<SyncRecord.SLEEP))!=0) mask|=1<<SyncRecord.BREATH;
        if(prefs.getBoolean(WORKOUT,false))mask|=1<<WORKOUT_BIT;
        if(prefs.getBoolean(HRV,false))mask|=1<<SyncRecord.HRV;
        if(prefs.getBoolean(SCALE,false))mask|=1<<SCALE_BIT;
        if(prefs.getBoolean(WRIST,false))mask|=1<<SyncRecord.WRIST;
        if(prefs.getBoolean(ECG,false))mask|=1<<ECG_BIT;
        return mask;
    }
    private HealthSyncConfig() {}
}
