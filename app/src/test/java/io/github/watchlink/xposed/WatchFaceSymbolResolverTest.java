package io.github.watchlink.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import org.junit.Test;

public final class WatchFaceSymbolResolverTest {

    @Test
    public void cacheRoundTripPreservesDesignerAndCallbackSymbols() {
        WatchFaceSymbolResolver.Symbols original = new WatchFaceSymbolResolver.Symbols(
                "com.huawei.watchface.l2", "f", "e", "m",
                "com.huawei.watchface.api.HwWatchFaceBtManager", "isSupportTryOut", "operateDevice",
                "com.huawei.watchface.mvp.model.filedownload.FilePuller", "deleteFile",
                "com.huawei.watchface.o0", "a",
                "com.huawei.watchface.m2", "a",
                "com.huawei.watchface.g2", "b", "b",
                "com.huawei.watchface.api.HwWatchFaceManager$4",
                "FAST_PATH");
        assertTrue(original.complete());
        assertTrue(original.hasCoreDumpAndInstall());

        Map<String, String> serialized = original.toMap();
        WatchFaceSymbolResolver.Symbols restored = WatchFaceSymbolResolver.Symbols.fromCache(serialized);
        assertNotNull(restored);
        assertEquals("CACHE", restored.source());
        assertEquals("com.huawei.watchface.g2", restored.designerHelperClass());
        assertEquals("b", restored.designerInstanceMethod());
        assertEquals("b", restored.designerInstallMethod());
        assertEquals("com.huawei.watchface.api.HwWatchFaceManager$4", restored.installCallbackClass());
    }

    @Test
    public void coreDumpAndInstallWorksWithoutForceTrialSymbols() {
        WatchFaceSymbolResolver.Symbols partial = new WatchFaceSymbolResolver.Symbols(
                "", "", "", "",
                "com.huawei.watchface.api.HwWatchFaceBtManager", "", "operateDevice",
                "com.huawei.watchface.mvp.model.filedownload.FilePuller", "deleteFile",
                "com.huawei.watchface.o0", "a",
                "", "",
                "com.huawei.watchface.g2", "b", "b",
                "com.huawei.watchface.api.HwWatchFaceManager$4",
                "DEX_SCAN");
        assertFalse(partial.complete());
        assertTrue(partial.hasCoreDumpAndInstall());
        assertNotNull(WatchFaceSymbolResolver.Symbols.fromCache(partial.toMap()));
    }

    @Test
    public void missingDesignerHelperRejectsCacheEntry() {
        WatchFaceSymbolResolver.Symbols broken = new WatchFaceSymbolResolver.Symbols(
                "com.huawei.watchface.l2", "f", "e", "m",
                "com.huawei.watchface.api.HwWatchFaceBtManager", "isSupportTryOut", "operateDevice",
                "com.huawei.watchface.mvp.model.filedownload.FilePuller", "deleteFile",
                "com.huawei.watchface.o0", "a",
                "com.huawei.watchface.m2", "a",
                "", "", "",
                "com.huawei.watchface.api.HwWatchFaceManager$4",
                "DEX_SCAN");
        assertFalse(broken.hasCoreDumpAndInstall());
        assertNull(WatchFaceSymbolResolver.Symbols.fromCache(broken.toMap()));
    }
}
