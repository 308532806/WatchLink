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
            enabled.add(HealthSyncConfig.NATIVE_PANEL);
            assertEquals("Mask "+bits,before,HealthSyncConfig.mask(preferences(enabled)));
        }
    }
}
