package io.github.watchlink.xposed;

import io.github.watchlink.wifi.WifiSyncWire;
import org.junit.Test;
import static org.junit.Assert.*;

public class WifiSyncHistoryTest {
    private static final String A = "a".repeat(64);
    private static final String B = "b".repeat(64);

    @Test public void unconfirmedSendExpiresFromFirstSendAndNeverCountsAsConfirmed() {
        WifiSyncHistory history = new WifiSyncHistory("");
        history.sentWithoutAck(A, 100, false);
        assertTrue(history.recentlySent(A, 101, false));
        assertFalse(history.recentlySent(B, 101, false));
        assertFalse(history.recentlySent(A, 99, false));
        assertFalse(history.recentlySent(A, 100 + WifiSyncHistory.UNCONFIRMED_COOLDOWN_MS, false));
        assertFalse(history.recentlySent(A, 102, true));
        history.sentWithoutAck(A, 103, true);
        assertTrue(history.recentlySent(A, 104, true));
        assertFalse(history.confirmed(A));
        assertEquals(0, history.confirmedCount());
        assertFalse(new WifiSyncWire.SyncResult(true, "SENT_NO_ACK_HOOK", -1).succeeded());
        assertFalse(new WifiSyncWire.SyncResult(true, "RECENT_UNCONFIRMED", -1).succeeded());
    }

    @Test public void onlyRealAckSurvivesRestart() {
        WifiSyncHistory history = new WifiSyncHistory("");
        history.sentWithoutAck(A, 100, false);
        WifiSyncHistory restarted = new WifiSyncHistory(history.confirm(B));
        assertFalse(restarted.confirmed(A));
        assertFalse(restarted.recentlySent(A, 101, false));
        assertTrue(restarted.confirmed(B));
        assertEquals(1, restarted.confirmedCount());
        assertTrue(new WifiSyncWire.SyncResult(true, "SKIPPED_DUP", 100000).succeeded());
    }
}
