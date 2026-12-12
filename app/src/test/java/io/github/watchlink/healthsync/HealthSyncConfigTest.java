package io.github.watchlink.healthsync;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class HealthSyncConfigTest {
    private SharedPreferences preferences(Set<String> enabled) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (p,m,args) -> { if(m.getName().equals("getBoolean"))return enabled.contains(args[0]); throw new UnsupportedOperationException(m.getName()); });
    }
    @Test public void panelDefaultsOffAndRemainsOutsideEveryMetricCombination() {
        List<String> metrics=List.of(HealthSyncConfig.ACTIVITY,HealthSyncConfig.HEART,HealthSyncConfig.OXYGEN,
                HealthSyncConfig.STRESS,HealthSyncConfig.SLEEP,HealthSyncConfig.HRV,HealthSyncConfig.WORKOUT,
                HealthSyncConfig.SCALE,HealthSyncConfig.WRIST,HealthSyncConfig.ECG);
        assertFalse(HealthSyncConfig.option(null,HealthSyncConfig.NATIVE_PANEL,false));
        assertEquals(HealthSyncConfig.NATIVE_PANEL,HealthSyncConfig.KEYS.get(HealthSyncConfig.KEYS.size()-1));
        assertEquals(0,HealthSyncConfig.mask(preferences(Set.of(HealthSyncConfig.NATIVE_PANEL))));
        for(int bits=0;bits<(1<<metrics.size());bits++) {
            Set<String> enabled=new HashSet<>(); enabled.add(HealthSyncConfig.ENABLED);
            for(int i=0;i<metrics.size();i++)if((bits&(1<<i))!=0)enabled.add(metrics.get(i));
            int before=HealthSyncConfig.mask(preferences(enabled));
            assertEquals(HealthSyncConfig.ALL, before);
            for(String metric:metrics)assertTrue(HealthSyncConfig.option(preferences(enabled),metric,false));
            enabled.add(HealthSyncConfig.NATIVE_PANEL);
            assertEquals("Mask "+bits,before,HealthSyncConfig.mask(preferences(enabled)));
        }
    }
    @Test public void theNextWriteChecksTheMasterSwitch() throws Exception {
        Set<String> enabled = new HashSet<>(List.of(HealthSyncConfig.ENABLED, HealthSyncConfig.HRV, HealthSyncConfig.HEART));
        var prefs = preferences(enabled);
        List<SyncRecord> points = new ArrayList<>();
        for (int i = 1; i <= 257; i++) points.add(new SyncRecord(SyncRecord.HRV, i, i+1, 30, 0, 0, 0, "UTC"));
        List<SyncRecord> committed = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> HrvImport.write(points, t -> false, batch -> {
            HealthSyncConfig.requireEnabled(prefs, 1 << SyncRecord.HRV);
            committed.addAll(batch);
            enabled.remove(HealthSyncConfig.ENABLED);
        }));
        assertEquals(256, committed.size());
    }
    @Test public void legacyGrantsDoNotExpandAndCloudIsIndependent() {
        var old = preferences(Set.of("health_sync_enabled",HealthSyncConfig.HEART,HealthSyncConfig.CLOUD));
        assertEquals(0,HealthSyncConfig.mask(old));
        assertFalse(HealthSyncConfig.option(old,HealthSyncConfig.HEART,false));
        var active = preferences(Set.of(HealthSyncConfig.ENABLED));
        for(int bit: SyncHistory.BITS) HealthSyncConfig.requireEnabled(active,1<<bit);
        assertFalse(HealthSyncConfig.option(active,HealthSyncConfig.CLOUD,false));
        assertThrows(IllegalStateException.class, () -> HealthSyncConfig.requireEnabled(active, 1<<31));
    }
}
