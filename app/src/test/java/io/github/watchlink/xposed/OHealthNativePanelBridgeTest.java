package io.github.watchlink.xposed;

import io.github.watchlink.healthsync.HealthDeviceWire;
import org.junit.Test;
import static org.junit.Assert.*;

public class OHealthNativePanelBridgeTest {
    @Test public void guardTargetsOnlySyntheticWatchIdentifiers() {
        assertTrue(OHealthNativePanelBridge.virtualId("watchlink_watch_fixture"));
        assertFalse(OHealthNativePanelBridge.virtualId(null));
        assertFalse(OHealthNativePanelBridge.virtualId("native-oppo-watch"));
        assertFalse(OHealthNativePanelBridge.virtualId("prefix_watchlink_watch_fixture"));
    }
    @Test public void previewAcceptsOnlyBoundedPngOrWebpBytes() {
        assertNull(OHealthNativePanelBridge.imageExtension(null));
        assertNull(OHealthNativePanelBridge.imageExtension(new byte[64]));
        assertNull(OHealthNativePanelBridge.imageExtension(new byte[HealthDeviceWire.MAX_IMAGE+1]));
        byte[] b=new byte[100];
        System.arraycopy(new byte[]{(byte)137,80,78,71,13,10,26,10},0,b,0,8);
        assertEquals(".png",OHealthNativePanelBridge.imageExtension(b));
        b[7]=0;assertNull(OHealthNativePanelBridge.imageExtension(b));
        System.arraycopy("RIFF0000WEBP".getBytes(java.nio.charset.StandardCharsets.US_ASCII),0,b,0,12);
        assertEquals(".webp",OHealthNativePanelBridge.imageExtension(b));
        b[8]=0;assertNull(OHealthNativePanelBridge.imageExtension(b));
    }
}
