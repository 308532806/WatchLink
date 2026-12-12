package io.github.watchlink.notify;

import static io.github.watchlink.notify.DisconnectNotificationQueue.Submission.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.watchlink.alarm.probe.TargetProfile;
import java.util.List;
import org.junit.Test;

public class DisconnectNotificationQueueTest {
    @Test public void nativeAndQuietUpdatesShareTheSourceGenerationBeforeChoosingVibration() {
        record Post(long time, String route) {}
        var queue = new DisconnectNotificationQueue<Post>(Post::time);
        queue.stage("wechat", new Post(100, "native"), 1, false);
        queue.stage("other", new Post(110, "native"), 2, false);
        queue.stage("wechat", new Post(120, "proxy"), 3, true);
        // The older Health post and its removal can both arrive after the daemon's newer proxy.
        queue.stage("wechat", new Post(100, "native"), 4, false);
        assertFalse(queue.cancelPosted("wechat", 0));
        assertFalse(queue.cancelPosted("wechat", 100));
        var batch = queue.snapshotForDelivery(5);
        assertEquals(2, batch.size());
        assertEquals("other", batch.get(0).dedupKey());
        assertFalse(batch.get(0).forceSilent());
        assertEquals("proxy", batch.get(1).payload().route());
        assertTrue(batch.get(1).forceSilent());
        assertTrue(queue.replacePending("wechat", new Post(140, "native"), 6, false));
        assertFalse(queue.isCurrent(batch.get(1), 7));
        assertTrue(queue.replacePending("wechat", new Post(120, "proxy"), 8, true));
        assertEquals("native", queue.snapshotForDelivery(9).get(1).payload().route());
        assertFalse(queue.cancelPosted("wechat", 120));
        assertTrue(queue.cancelPosted("wechat", 140));
    }

    @Test public void stagedMessagesRequireTheSameConfirmedWatchThroughoutReplay() {
        var queue = new DisconnectNotificationQueue<String>();
        assertFalse(queue.hasTarget());
        assertFalse(queue.confirmTarget(null));
        assertFalse(queue.confirmTarget("watch-a"));
        assertTrue(queue.hasTarget());
        queue.stage("a", "one", 1_000, false);
        queue.stage("b", "two", 1_100, false);
        assertTrue(queue.confirmTarget("watch-a"));
        var batch = queue.snapshotForDelivery(6_000);
        assertTrue(queue.takeForDelivery(batch.get(0), 6_001));
        assertFalse(queue.confirmTarget("watch-b"));
        assertFalse(queue.isCurrent(batch.get(1), 6_100));
        assertTrue(queue.isEmpty(6_101));
        queue.stage("b", "other watch", 7_000, false);
        assertFalse(queue.confirmTarget(null));
        assertFalse(queue.hasTarget());
        assertTrue(queue.isEmpty(7_001));
    }

    @Test public void retryAfter59SecondsCannotExtendExpiryAndUnknownDoesNotRetry() {
        var queue = new DisconnectNotificationQueue<String>();
        queue.stage("a", "native", 0, false);
        var item = queue.snapshotForDelivery(59_000).get(0);
        assertEquals(FAILED, queue.submitIfCurrent(item, 59_000, () -> FAILED));
        assertEquals(0, queue.snapshotForDelivery(59_005).get(0).stagedAtElapsedMs());
        assertTrue(queue.isEmpty(60_001));
        queue.stage("a", "proxy", 61_000, true);
        var next = queue.snapshotForDelivery(61_001).get(0);
        assertEquals(UNKNOWN, queue.submitIfCurrent(next, 61_002, () -> UNKNOWN));
        assertEquals(GONE, queue.submitIfCurrent(next, 61_003, () -> { throw new AssertionError(); }));
    }

    @Test public void replayRefusalDoesNotRefreshExpiryAndLaterSuccessConsumesOnlyThatRevision() {
        var q = new DisconnectNotificationQueue<String>(1000, 5);
        q.stage("a", "first", 100, false);
        var first = q.snapshotForDelivery(200).get(0);
        assertEquals(FAILED, q.deliverIfCurrent(first, 200, () -> false));
        assertEquals(100, q.snapshotForDelivery(400).get(0).stagedAtElapsedMs());
        assertEquals(ACCEPTED, q.deliverIfCurrent(first, 450, () -> true));
        assertTrue(q.isEmpty(460));

        q.stage("a", "second", 500, false);
        var second = q.snapshotForDelivery(505).get(0);
        assertEquals(FAILED, q.deliverIfCurrent(second, 510, () -> false));
        assertEquals(991, q.nextExpiryDelay(510));
        assertEquals(-1, q.nextExpiryDelay(1501));
        assertEquals(GONE, q.deliverIfCurrent(second, 1501, () -> { throw new AssertionError(); }));
    }

    @Test public void failedOrCompletedDeliveryCannotResurrectDeletedOrSupersededMessage() {
        var q = new DisconnectNotificationQueue<String>();
        q.stage("a", "old", 100, false);
        var first = q.snapshotForDelivery(200).get(0);
        assertEquals(FAILED, q.deliverIfCurrent(first, 210, () -> { q.removeByKey("a"); return false; }));
        assertTrue(q.isEmpty(220));

        q.stage("a", "old", 230, false);
        var second = q.snapshotForDelivery(240).get(0);
        assertEquals(ACCEPTED, q.deliverIfCurrent(second, 250, () -> {
            q.stage("a", "replacement", 251, false);
            return true;
        }));
        assertEquals("replacement", q.snapshotForDelivery(260).get(0).payload());
        assertEquals(GONE, q.deliverIfCurrent(second, 260, () -> { throw new AssertionError(); }));
    }

    @Test public void expiringAnInFlightReplayStillOrdersTheNewerOnlinePushAfterIt() {
        var q = new DisconnectNotificationQueue<String>(100, 5);
        q.stage("key", "old", 1_000, false);
        var replay = q.snapshotForDelivery(1_099).get(0);
        assertEquals(ACCEPTED, q.deliverIfCurrent(replay, 1_099, () -> {
            assertTrue(q.hasPendingDelivery(1_101));
            assertFalse(q.freezeIfEmpty(1_101));
            return q.replacePending("key", "new", 1_101, true);
        }));
        var next = q.snapshotForDelivery(1_102).get(0);
        assertEquals("new", next.payload());
        assertTrue(next.forceSilent());
    }

    @Test public void hotReloadWaitsForLivePayloadsThenSealsTheEmptyQueue() {
        var q = new DisconnectNotificationQueue<String>(100, 5);
        q.stage("key", "offline", 0, false);
        assertFalse(q.freezeIfEmpty(70));
        assertTrue(q.replacePending("key", "replacement", 80, false));
        assertFalse(q.freezeIfEmpty(180));
        assertTrue(q.freezeIfEmpty(181));
        assertEquals(0, q.stage("late", "native", 182, false));
        assertFalse(q.restageIfFresh("late", "native", 182, false, 183));
        assertTrue(q.isEmpty(183));
    }

    @Test public void onlineUpdatesSupersedeQueuedAndInFlightReplays() {
        var q = new DisconnectNotificationQueue<String>();
        assertFalse(q.replacePending("key", "online only", 1_000, false));
        q.stage("key", "offline", 1_000, false);
        var old = q.snapshotForDelivery(1_100).get(0);
        assertTrue(q.replacePending("key", "online", 1_200, false));
        assertEquals(GONE, q.deliverIfCurrent(old, 1_300, () -> { throw new AssertionError(); }));
        var online = q.snapshotForDelivery(1_300).get(0);
        assertEquals("online", online.payload());
        assertEquals(ACCEPTED, q.deliverIfCurrent(online, 1_400, () ->
                q.replacePending("key", "newest", 1_400, true)));
        var newest = q.snapshotForDelivery(1_500).get(0);
        assertEquals("newest", newest.payload());
        assertTrue(newest.forceSilent());
        assertEquals(ACCEPTED, q.deliverIfCurrent(newest, 1_500, () -> true));
        assertTrue(q.isEmpty(1_500));
    }

    @Test public void interruptedBatchKeepsOnlyUnsentItemsWithOriginalTtl() {
        var q = new DisconnectNotificationQueue<String>();
        q.stage("a", "first", 1_000, false);
        q.stage("b", "second", 2_000, false);
        q.stage("c", "third", 3_000, false);
        var batch = q.snapshotForDelivery(4_000);
        assertTrue(q.takeForDelivery(batch.get(0), 4_000));
        // Disconnect cancels the next timer. No callback is needed to restore b/c.
        var reconnected = q.snapshotForDelivery(5_000);
        assertEquals(List.of("b", "c"), reconnected.stream().map(i -> i.dedupKey()).toList());
        assertTrue(reconnected.get(0).forceSilent());
        assertFalse(reconnected.get(1).forceSilent());
        assertEquals(2_000, reconnected.get(0).stagedAtElapsedMs());
        assertFalse(q.takeForDelivery(reconnected.get(0), 62_001));
        assertTrue(q.takeForDelivery(reconnected.get(1), 62_001));
    }

    @Test public void dismissAndUpdateInvalidateAlreadyScheduledBatchItems() {
        var q = new DisconnectNotificationQueue<String>();
        q.stage("a", "removed", 1_000, false);
        q.stage("b", "old", 1_000, false);
        var batch = q.snapshotForDelivery(2_000);
        q.removeByKey("a");
        q.stage("b", "new", 2_000, false);
        assertFalse(q.takeForDelivery(batch.get(0), 2_001));
        assertFalse(q.takeForDelivery(batch.get(1), 2_001));
        var next = q.snapshotForDelivery(2_001);
        assertEquals(1, next.size());
        assertEquals("new", next.get(0).payload());
        assertTrue(q.takeForDelivery(next.get(0), 2_001));
        assertFalse(q.takeForDelivery(next.get(0), 2_002));
    }

    @Test public void removalThenSameMillisecondRepostCannotReuseOldBatchIdentity() {
        var q = new DisconnectNotificationQueue<String>();
        q.stage("same", "content", 1_000, false);
        var old = q.snapshotForDelivery(1_000).get(0);
        q.removeByKey("same");
        q.stage("same", "content", 1_000, false);
        assertFalse(q.takeForDelivery(old, 1_000));
        assertTrue(q.takeForDelivery(q.snapshotForDelivery(1_000).get(0), 1_000));
    }

    @Test public void clearingAndCapacityEvictionAlsoInvalidateScheduledItems() {
        var q = new DisconnectNotificationQueue<String>(60_000, 2);
        q.stage("a", "a", 1_000, false);
        q.stage("b", "b", 2_000, false);
        var batch = q.snapshotForDelivery(3_000);
        q.stage("c", "c", 3_000, false);
        assertFalse(q.takeForDelivery(batch.get(0), 3_000));
        assertEquals(2, q.size(3_000));
        q.clear();
        assertFalse(q.takeForDelivery(batch.get(1), 3_000));
    }


    @Test
    public void singleMessageVibratesNormally() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "msg1", 10_000L, false);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(25_000L);
        assertEquals(1, out.size());
        assertEquals("msg1", out.get(0).payload());
        assertFalse(out.get(0).forceSilent());
        assertTrue(q.isEmpty(25_000L));
    }

    @Test
    public void multipleMessagesOnlyNewestVibratesOthersForcedSilent() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "msg1", 1_000L, false);
        q.stage("k2", "msg2", 2_000L, false);
        q.stage("k3", "msg3", 3_000L, false);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(20_000L);
        assertEquals(3, out.size());
        assertEquals("msg1", out.get(0).payload());
        assertTrue(out.get(0).forceSilent());
        assertEquals("msg2", out.get(1).payload());
        assertTrue(out.get(1).forceSilent());
        assertEquals("msg3", out.get(2).payload());
        assertFalse(out.get(2).forceSilent());
    }

    @Test
    public void maxFiveMessagesEvictsOldestAndKeepsLatestFive() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        for (int i = 1; i <= 7; i++) {
            q.stage("k" + i, "msg" + i, i * 1_000L, false);
        }

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(10_000L);
        assertEquals(5, out.size());
        assertEquals("msg3", out.get(0).payload());
        assertEquals("msg4", out.get(1).payload());
        assertEquals("msg5", out.get(2).payload());
        assertEquals("msg6", out.get(3).payload());
        assertEquals("msg7", out.get(4).payload());
        for (int i = 0; i < 4; i++) {
            assertTrue("Expected silent for index " + i, out.get(i).forceSilent());
        }
        assertFalse(out.get(4).forceSilent());
    }

    @Test
    public void ttlOneMinuteExpiresStaleMessages() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "old1", 1_000L, false);
        q.stage("k2", "fresh2", 50_000L, false);

        // At t = 61_001ms: k1 age is 60_001ms (> 60_000ms expired), k2 age is 11_001ms (fresh).
        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(61_001L);
        assertEquals(1, out.size());
        assertEquals("fresh2", out.get(0).payload());
        assertFalse(out.get(0).forceSilent());
    }

    @Test
    public void exactOneMinuteBoundaryStillValid() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "boundary", 10_000L, false);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(70_000L);
        assertEquals(1, out.size());
        assertEquals("boundary", out.get(0).payload());
    }

    @Test
    public void duplicateKeyReplacesAndMovesToTail() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "v1", 1_000L, false);
        q.stage("k2", "other", 2_000L, false);
        q.stage("k1", "v2", 5_000L, false);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(10_000L);
        assertEquals(2, out.size());
        assertEquals("other", out.get(0).payload());
        assertTrue(out.get(0).forceSilent());
        assertEquals("v2", out.get(1).payload());
        assertFalse(out.get(1).forceSilent());
    }

    @Test
    public void removeByKeyDropsDismissedNotification() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "msg1", 1_000L, false);
        q.stage("k2", "msg2", 2_000L, false);
        assertTrue(q.removeByKey("k2"));
        assertFalse(q.removeByKey("k999"));

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(10_000L);
        assertEquals(1, out.size());
        assertEquals("msg1", out.get(0).payload());
        assertFalse(out.get(0).forceSilent());
    }

    @Test
    public void originallySilentItemsDoNotStealSingleVibrateSlot() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "normal1", 1_000L, false);
        q.stage("k2", "normal2", 2_000L, false);
        q.stage("k3", "silent3", 3_000L, true);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(10_000L);
        assertEquals(3, out.size());
        assertTrue(out.get(0).forceSilent());   // normal1 -> forced silent
        assertFalse(out.get(1).forceSilent());  // normal2 -> single vibrating push
        assertTrue(out.get(2).forceSilent());   // silent3 -> remains silent
    }

    @Test
    public void allOriginallySilentProducesZeroVibratingItems() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        q.stage("k1", "s1", 1_000L, true);
        q.stage("k2", "s2", 2_000L, true);

        List<DisconnectNotificationQueue.DeliveryItem<String>> out = q.drainForDelivery(10_000L);
        assertEquals(2, out.size());
        assertTrue(out.get(0).forceSilent());
        assertTrue(out.get(1).forceSilent());
    }

    @Test
    public void restageIfFreshPreservesOriginalTtl() {
        DisconnectNotificationQueue<String> q = new DisconnectNotificationQueue<>();
        assertTrue(q.restageIfFresh("k1", "msg1", 10_000L, false, 40_000L));
        assertFalse(q.restageIfFresh("k2", "expired", 10_000L, false, 70_001L));
        // k1 was also pruned at 70_001L because its original timestamp was 10_000L!
        assertTrue(q.isEmpty(70_001L));
    }

    @Test
    public void eligibilityExcludesControlLiveCallAlarmAndClock() {
        assertTrue(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, false, "com.tencent.mm", "msg"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                "notificationSwitchChangeType", null, false, false, "com.tencent.mm", "msg"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, "LIVE_NOTIFICATION_PUSH", false, false, "com.sankuai.meituan", "msg"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, true, false, "com.tencent.mm", "msg"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, true, "com.whatsapp", "msg"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, false, "com.tencent.mm", "call"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, false, "com.tencent.mm", "imcall"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, false, "com.tencent.mm", "alarm"));
        assertFalse(DisconnectNotificationQueue.isEligibleForStaging(
                null, null, false, false, TargetProfile.CLOCK.packageName, "msg"));
    }

    @Test
    public void dedupKeyPrefersNotyKeyThenAltKeyThenContentFallback() {
        assertEquals("sbn|1", DisconnectNotificationQueue.dedupKey("sbn|1", "alt", "pkg", "t", "b"));
        assertEquals("alt", DisconnectNotificationQueue.dedupKey("", "alt", "pkg", "t", "b"));
        assertEquals("pkg|t|b", DisconnectNotificationQueue.dedupKey(null, null, "pkg", "t", "b"));
    }
}
