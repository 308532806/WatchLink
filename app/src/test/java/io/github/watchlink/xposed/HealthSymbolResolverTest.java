package io.github.watchlink.xposed;

import java.io.File;
import org.junit.Test;
import static org.junit.Assert.*;

public class HealthSymbolResolverTest {
    @Test public void symbolsRoundTripThroughApkSymbolCacheAndInvalidateOnUpdate() {
        HealthSymbolResolver.Symbols scanned = new HealthSymbolResolver.Symbols(
                "eqd", "zcj",
                "com.huawei.devicesdk.service.DevicesManagementService$8",
                "nfz", "oai", "oca", "eqe", "nhp", "ocp", "j", "ncd", "occ", "g", "b",
                new HealthBatterySymbols("e", HealthBatterySymbols.MANAGER + "$b", "e", "a"), "DEX_SCAN");
        assertTrue(scanned.completeSdk());

        ApkSymbolCache cache = new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        cache.write(HealthSymbolResolver.SCHEMA + "|/health.apk:900:1000", scanned.toMap());

        HealthSymbolResolver.Symbols cached = HealthSymbolResolver.Symbols.fromCache(
                cache.read(HealthSymbolResolver.SCHEMA + "|/health.apk:900:1000"));
        assertNotNull(cached);
        assertEquals("CACHE", cached.source());
        assertEquals("eqd", cached.deviceCatalogClass());
        assertEquals("zcj", cached.sendFacadeClass());
        assertEquals("com.huawei.devicesdk.service.DevicesManagementService$8", cached.receiveCallbackClass());
        assertEquals("nfz", cached.deviceMgrFactoryClass());
        assertEquals("oai", cached.wifiSyncMgrClass());
        assertEquals("oca", cached.liveNotifyMgrClass());
        assertEquals("eqe", cached.sampleCommandApiClass());
        assertEquals("nhp", cached.sleepStatusMgrClass());
        assertEquals("ocp", cached.notifySendDataClass());
        assertEquals("j", cached.notifyReminderMethod());
        assertEquals("ncd", cached.batteryInfoClass());
        assertEquals("occ", cached.iconPushMgrClass());
        assertEquals("g", cached.iconCloudListMethod());
        assertEquals("b", cached.iconSendSingleMethod());
        assertEquals(scanned.status(), cached.status());
        assertTrue(cached.completeSdk());

        assertNull(HealthSymbolResolver.Symbols.fromCache(cache.read(HealthSymbolResolver.SCHEMA + "|/health.apk:901:1000")));
    }

    @Test public void resolvesHealth17010330AndCachesThePreviousDictionary() {
        check(HealthApkFixtures.health17010330(), new HealthSymbolResolver.Symbols("eqd", "zcj",
                "com.huawei.devicesdk.service.DevicesManagementService$8", "nfz", "oai", "oca",
                "eqe", "nhp", "ocp", "j", "ncd", "occ", "g", "b",
                new HealthBatterySymbols("e", HealthBatterySymbols.MANAGER + "$b", "e", "a"), "DEX_SCAN"));
    }

    @Test public void resolvesHealth17011300AndCachesTheNewDictionary() {
        check(HealthApkFixtures.health17011300(), new HealthSymbolResolver.Symbols("eqi", "zcw",
                "com.huawei.devicesdk.service.DevicesManagementService$9", "ngf", "oaq", "ock",
                "eqk", "nhv", "ocz", "j", "nci", "ocj", "f", "c",
                new HealthBatterySymbols("e", HealthBatterySymbols.MANAGER + "$d", "b", "b"), "DEX_SCAN"));
    }

    private static void check(File apk, HealthSymbolResolver.Symbols expected) {
        var cache = new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        assertEquals(expected, HealthSymbolResolver.resolve(null, cache, apk.getAbsolutePath()));
        var cached = HealthSymbolResolver.resolve(null, cache, apk.getAbsolutePath());
        assertEquals("CACHE", cached.source());
        assertEquals(expected.toMap(), cached.toMap());
    }
}
