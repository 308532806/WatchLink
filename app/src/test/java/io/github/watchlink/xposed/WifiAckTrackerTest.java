package io.github.watchlink.xposed;

import io.github.watchlink.wifi.HuaweiWifiSyncCodec;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class WifiAckTrackerTest {
    private final Set<String> saved = new HashSet<>();
    private static final HuaweiWifiSyncCodec.Ack OK = new HuaweiWifiSyncCodec.Ack(true, true, HuaweiWifiSyncCodec.ACK_SUCCESS);

    private WifiAckTracker tracker() {
        return new WifiAckTracker(saved, keys -> {
            saved.clear();
            saved.addAll(keys);
            return true;
        });
    }

    @Test public void lateReplyFreesOnlyItsOwnWatchAndNeverConfirmsTheNextNetwork() throws Exception {
        String watch = WifiAckTracker.deviceKey("aa:bb");
        assertEquals(watch, WifiAckTracker.deviceKey("AA:BB"));
        var tracker = tracker();
        var first = tracker.begin(watch);
        tracker.finish(first); // timed out A
        assertNull(tracker.begin(watch));
        var other = tracker.begin("other");
        tracker.received(watch, OK, tracker.latestGeneration());
        assertFalse(first.isDone());
        assertFalse(other.isDone());
        tracker.received("other", OK, tracker.latestGeneration());
        assertEquals(OK, other.join());
        tracker.finish(other);
        var second = tracker.begin(watch);
        assertFalse(second.isDone());
        tracker.received(watch, OK, tracker.latestGeneration());
        assertEquals(OK, second.join());
    }

    @Test public void unansweredSlotSurvivesReloadAndIsReleasedByAnObservedDisconnect() throws Exception {
        var old = tracker();
        old.begin("a");
        old.close();
        var current = tracker();
        assertNull(current.begin("a"));
        current.forgetDisconnected(() -> Set.of("a"));
        assertNull(current.begin("a"));
        current.forgetDisconnected(Set::of);
        var next = current.begin("a");
        current.received("b", OK, current.latestGeneration());
        current.received("a", HuaweiWifiSyncCodec.Ack.INVALID, current.latestGeneration());
        assertFalse(next.isDone());
        current.received("a", OK, current.latestGeneration());
        assertEquals(OK, next.join());
        assertTrue(saved.isEmpty());
    }

    @Test public void queuedFrameCannotClaimARequestCreatedAfterCapture() {
        var tracker = tracker();
        var first = tracker.begin("a");
        long atCapture = tracker.latestGeneration();
        tracker.finish(first);
        var next = tracker.begin("b");
        tracker.received("b", OK, atCapture);
        assertFalse(next.isDone());
        tracker.received("b", OK, tracker.latestGeneration());
        assertEquals(OK, next.join());
    }

    @Test public void unobservedSendsRequireANewLinkBeforeTrustingReplies() throws Exception {
        var tracker = tracker();
        tracker.sendingWithoutObserver("a");
        tracker.sendingWithoutObserver("a");
        tracker.close();
        var fresh = tracker();
        fresh.received("a", OK, fresh.latestGeneration());
        assertNull(fresh.begin("a"));
        fresh.forgetDisconnected(Set::of);
        assertNotNull(fresh.begin("a"));
    }
}
