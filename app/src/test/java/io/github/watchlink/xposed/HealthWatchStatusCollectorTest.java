package io.github.watchlink.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import io.github.watchlink.healthsync.HuaweiHealthReader;
import org.junit.Test;

public class HealthWatchStatusCollectorTest {
    @Test
    public void preservesMigratedHealthIdWhenAddressCaseChanges() throws Exception {
        String legacyAddress = "aa:bb:cc:dd:ee:ff";
        var migrated = HealthWatchStatusCollector.CachedIdentity.EMPTY.forAddress(legacyAddress);
        assertEquals(HuaweiHealthReader.hash("device:" + legacyAddress), migrated.healthId());

        var restored = new HealthWatchStatusCollector.CachedIdentity(migrated.cardId(), migrated.healthId());
        assertEquals(migrated, restored.forAddress("AA:BB:CC:DD:EE:FF").forAddress(legacyAddress));
    }

    @Test
    public void derivesBothIdsForReplacementWatchAndRepairsMissingHealthId() throws Exception {
        var oldWatch = HealthWatchStatusCollector.CachedIdentity.EMPTY.forAddress("aa:bb:cc:dd:ee:ff");
        String replacementAddress = "aa:bb:cc:dd:ee:01";
        var replacement = oldWatch.forAddress(replacementAddress);
        assertNotEquals(oldWatch.cardId(), replacement.cardId());
        assertEquals(HuaweiHealthReader.hash("device:" + replacementAddress), replacement.healthId());
        assertEquals(replacement, new HealthWatchStatusCollector.CachedIdentity(replacement.cardId(), "")
                .forAddress(replacementAddress));
    }

    @Test
    public void parsesStandardHuaweiBatteryResponseFrame() {
        // Service 1, Command 8, Tag 0x01, Len 0x01, Value 0x56 (86%)
        byte[] frame = new byte[]{0x01, 0x08, 0x01, 0x01, 0x56};
        assertTrue(HealthWatchStatusCollector.isBatteryResponseFrame(frame));
        assertEquals(86, HealthWatchStatusCollector.parseBatteryResponseFrame(frame));
    }

    @Test
    public void parsesBatteryWhenOtherTlvsPrecedeTagOne() {
        // Service 1, Command 8, Tag 0x02 len 0x03 (earbuds), Tag 0x01 len 0x01 value 0x4B (75%)
        byte[] frame = new byte[]{0x01, 0x08, 0x02, 0x03, 0x50, 0x50, 0x64, 0x01, 0x01, 0x4B};
        assertEquals(75, HealthWatchStatusCollector.parseBatteryResponseFrame(frame));
    }

    @Test
    public void clampsOverHundredAndRejectsUnknownOrTimeout() {
        assertEquals(100, HealthWatchStatusCollector.parseBatteryResponseFrame(
                new byte[]{0x01, 0x08, 0x01, 0x01, 0x70}));
        assertEquals(0, HealthWatchStatusCollector.parseBatteryResponseFrame(
                new byte[]{0x01, 0x08, 0x01, 0x01, 0x00}));
        assertEquals(-1, HealthWatchStatusCollector.parseBatteryResponseFrame(
                new byte[]{0x01, 0x08, 0x01, 0x01, (byte) 0xFF}));
        assertEquals(-1, HealthWatchStatusCollector.parseBatteryResponseFrame(
                new byte[]{0x01, 0x08, 0x7F, 0x04, 0x00, 0x01, (byte) 0x86, (byte) 0xA0}));
    }

    @Test
    public void rejectsNonBatteryOrTruncatedFrames() {
        assertFalse(HealthWatchStatusCollector.isBatteryResponseFrame(null));
        assertFalse(HealthWatchStatusCollector.isBatteryResponseFrame(new byte[]{0x01, 0x08, 0x01, 0x01}));
        assertFalse(HealthWatchStatusCollector.isBatteryResponseFrame(new byte[]{0x08, 0x09, 0x01, 0x01, 0x50}));
        assertEquals(-1, HealthWatchStatusCollector.parseBatteryResponseFrame(new byte[]{0x01, 0x08, 0x01, 0x05, 0x50}));
    }
}
