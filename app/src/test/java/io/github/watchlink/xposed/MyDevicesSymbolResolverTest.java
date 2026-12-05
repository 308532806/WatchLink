package io.github.watchlink.xposed;

import java.util.Map;
import org.junit.Assume;
import org.junit.Test;
import static org.junit.Assert.*;

public class MyDevicesSymbolResolverTest {
    @Test public void roundTripsThroughApkSymbolCache() {
        MyDevicesSymbolResolver.Symbols scanned = new MyDevicesSymbolResolver.Symbols(
                "host.Query", "host.Icons", "resolveIcon", "DEX_SCAN");
        assertTrue(scanned.ready());
        assertTrue(scanned.placeholderReady());
        ApkSymbolCache cache = new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        cache.write("mydevices-v2|/MyDevices.apk:100:200", scanned.toMap());
        MyDevicesSymbolResolver.Symbols cached = MyDevicesSymbolResolver.Symbols.fromCache(
                cache.read("mydevices-v2|/MyDevices.apk:100:200"));
        assertNotNull(cached);
        assertEquals("CACHE", cached.source());
        assertEquals(scanned.providerQueryClass(), cached.providerQueryClass());
        assertEquals(scanned.placeholderIconClass(), cached.placeholderIconClass());
        assertEquals(scanned.placeholderIconMethod(), cached.placeholderIconMethod());
    }

    @Test public void unavailablePlaceholderDoesNotDisableCoreOrForceRepeatedScans() {
        var partial = new MyDevicesSymbolResolver.Symbols("host.Query", "", "", "DEX_SCAN");
        var cached = MyDevicesSymbolResolver.Symbols.fromCache(partial.toMap());
        assertNotNull(cached);
        assertTrue(cached.ready());
        assertFalse(cached.placeholderReady());
        assertFalse(new MyDevicesSymbolResolver.Symbols("host.Query", "host.Icons", null, "DEX_SCAN").placeholderReady());
    }

    @Test public void staleCacheCannotHideTheNewPlaceholderSymbols() {
        assertNull(MyDevicesSymbolResolver.Symbols.fromCache(Map.of("providerQueryClass", "host.Query")));
        assertNull(MyDevicesSymbolResolver.Symbols.fromCache(Map.of()));
        assertNull(MyDevicesSymbolResolver.Symbols.fromCache(null));
    }

    @Test public void scansRealPulledMyDevicesApkWhenAvailableLocally() {
        String apk = System.getenv("WATCHLINK_MYDEVICES_APK");
        Assume.assumeTrue(apk != null);
        ApkSymbolCache cache = new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        MyDevicesSymbolResolver.Symbols scanned = MyDevicesSymbolResolver.resolve(null, cache, apk);
        assertNotNull(scanned);
        assertTrue(scanned.ready());
        assertEquals("DEX_SCAN", scanned.source());
        assertTrue(scanned.placeholderReady());

        MyDevicesSymbolResolver.Symbols cached = MyDevicesSymbolResolver.resolve(null, cache, apk);
        assertNotNull(cached);
        assertEquals("CACHE", cached.source());
        assertEquals(scanned.toMap(), cached.toMap());
    }
}
