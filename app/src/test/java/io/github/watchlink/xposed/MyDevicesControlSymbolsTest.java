package io.github.watchlink.xposed;

import org.junit.Test;
import org.junit.Assume;
import static org.junit.Assert.*;

public class MyDevicesControlSymbolsTest {
    @Test public void resolvesRealHostAndCachesByApk() {
        String apk=System.getenv("WATCHLINK_MYDEVICES_APK");Assume.assumeNotNull(apk);
        var cache=new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        var found=MyDevicesControlSymbols.resolve(cache,new String[]{apk});
        assertEquals("com.heytap.mydevices.core.settings.SettingsRepository",found.get("settings"));
        assertEquals("com.heytap.mydevices.core.controlcenter.ControlCenterManager#pullDeviceSpaceInfo",found.get("pull"));
        assertEquals(found,MyDevicesControlSymbols.resolve(cache,new String[]{apk}));
    }
    @Test public void unavailableApkCannotInstallGuessedHooks() {
        assertTrue(MyDevicesControlSymbols.scan("/missing.apk").isEmpty());
    }
}
