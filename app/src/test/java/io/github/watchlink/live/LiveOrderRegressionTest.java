package io.github.watchlink.live;

import static org.junit.Assert.*;
import org.junit.Test;

public class LiveOrderRegressionTest {
    private static LiveWindowPayload card(String source, String kind, String text, long observed) {
        String prefix = kind.equals("QUEUE") ? "game-fb:" : "";
        return new LiveWindowPayload(source, prefix + source + ":1", "demo.task", "任务", text, "任务", text,
                kind, -1, 0).withObservation(observed);
    }

    @Test public void newerEtaWinsAcrossSourcesAndCanIncrease() {
        LiveDeliverySources flow = new LiveDeliverySources();
        String id = DeliveryIdentity.order("demo.task","example");
        var a = card("DAEMON","DELIVERY","正在配送，10分钟",100).withDeliveryIdentity(id,"demo.task");
        var b = card("UMS","DELIVERY","正在配送，1分钟",300).withDeliveryIdentity(id,"demo.task");
        var c = card("DAEMON","DELIVERY","正在配送，8分钟",250).withDeliveryIdentity(id,"demo.task");
        flow.upsert(a,100);
        assertEquals(b.text(),flow.upsert(b,310).get(0).text());
        assertEquals(b.text(),flow.upsert(c,320).get(0).text());
        var d = card("DAEMON","DELIVERY","正在配送，9分钟",330).withDeliveryIdentity(id,"demo.task");
        assertEquals(d.text(),flow.upsert(d,340).get(0).text());
    }

    @Test public void newOrderAfterCompletionMayReuseANotificationId() {
        var flow = new LiveDeliverySources();
        flow.upsert(card("DAEMON","DELIVERY","已送达",100),100);
        assertEquals("商家正在备餐",flow.upsert(card("DAEMON","DELIVERY","商家正在备餐",200),200).get(0).text());
    }

    @Test public void pickupFollowsFreshUpdateWithoutRollingBackOnOldSnapshot() {
        var flow = new LivePickupSources();
        String id = PickupIdentity.structured("demo.task","A123","商店");
        var a = card("DAEMON","PICK_UP","制作中",100).withPickupIdentity(id);
        var b = card("UMS","PICK_UP","可以取餐",200).withPickupIdentity(id);
        flow.upsert(a,100);
        assertEquals(b.text(),flow.upsert(b,210).get(0).text());
        assertEquals(b.text(),flow.upsert(a.withObservation(300),310).get(0).text());
    }

    @Test public void gameCountdownDeduplicatesImmediateAlertsAndResetsOnNewRound() {
        assertEquals(65,GameReviveCoordinator.parseRemainingSeconds("复活 1分05秒"));
        assertEquals(127,GameReviveCoordinator.parseRemainingSeconds("2 分钟 7 秒"));
        var coord = new GameReviveCoordinator();
        assertNotNull(coord.onUpsert(card("DAEMON","QUEUE","复活 4秒",100),100,5).immediateAlert());
        assertNull(coord.onUpsert(card("UMS","QUEUE","复活 4秒",200),200,5).immediateAlert());
        var next = coord.onUpsert(card("DAEMON","QUEUE","复活 36秒",30000),30000,5);
        assertEquals(Long.valueOf(61000),next.scheduleAtElapsedMs());
    }

    @Test public void duplicateTimerCallbacksOnlyAlertOnce() {
        var coord = new GameReviveCoordinator();
        var a = card("DAEMON","QUEUE","复活 20秒",100);
        var b = card("UMS","QUEUE","复活 19秒",1000);
        var first=coord.onUpsert(a,100,5);
        var second=coord.onUpsert(b,1000,5);
        assertNotNull(coord.onTimerFired(b.stableKey(),second.generation(),15000,5));
        assertNull(coord.onTimerFired(a.stableKey(),first.generation(),15100,5));
    }
}
