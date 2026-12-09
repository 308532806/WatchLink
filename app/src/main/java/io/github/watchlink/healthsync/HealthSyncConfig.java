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
    private record Metric(int mask, String key) {}
    private static final List<Metric> METRICS = List.of(
            new Metric(1 << SyncRecord.ACTIVITY, ACTIVITY), new Metric(1 << SyncRecord.HEART, HEART),
            new Metric(1 << SyncRecord.OXYGEN, OXYGEN), new Metric(1 << SyncRecord.STRESS, STRESS),
            new Metric((1 << SyncRecord.SLEEP) | (1 << SyncRecord.BREATH), SLEEP),
            new Metric(1 << WORKOUT_BIT, WORKOUT), new Metric(1 << SyncRecord.HRV, HRV),
            new Metric(1 << SCALE_BIT, SCALE), new Metric(1 << SyncRecord.WRIST, WRIST),
            new Metric(1 << ECG_BIT, ECG));

    public static int mask(android.content.SharedPreferences prefs) {
        return enabledMask(prefs, ~0);
    }

    private static int enabledMask(android.content.SharedPreferences prefs, int requested) {
        if (prefs == null || !prefs.getBoolean(ENABLED, false)) return 0;
        int enabled = 0;
        for (Metric metric : METRICS) {
            if ((requested & metric.mask()) != 0 && prefs.getBoolean(metric.key(), false)) enabled |= metric.mask();
        }
        return enabled;
    }

    public static void requireEnabled(android.content.SharedPreferences prefs, int requested) {
        if (requested == 0 || (enabledMask(prefs, requested) & requested) != requested)
            throw new IllegalStateException("SYNC_DISABLED");
    }
    private HealthSyncConfig() {}
}
