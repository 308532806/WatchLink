package io.github.watchlink.validation;

import org.junit.Test;
import static org.junit.Assert.*;

public class PhoneRingWireTest {
    private static final String KEY = "a".repeat(64);

    @Test public void twoAndFiveRingSequencesKeepTheirIntervalThroughTheFinalOpen() {
        for (int rings : new int[]{2, 5}) {
            for (int priorSnoozes = 0; priorSnoozes < rings; priorSnoozes++) {
                boolean canSnooze = priorSnoozes < rings - 1;
                PhoneRingWire.Event event = PhoneRingWire.Event.ring(KEY, 100, 50, priorSnoozes, 15, canSnooze, true);
                assertEquals(15, event.wireSnoozeMinutes());
                assertEquals(canSnooze ? 15 : 0, event.snoozeMinutes());
                assertEquals(canSnooze, event.allowsAction("SNOOZE"));
                assertTrue(event.allowsAction("DISMISS"));
            }
        }
    }

    @Test public void fallbackRequiresAPriorSnoozeExplicitNativeDenialAndValidInterval() {
        assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 0, 15, false, true));
        assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 1, 15, null, true));
        for (int invalid : new int[]{0, 6, 35}) {
            assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 1, invalid, false, true));
            assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 1, invalid, true, true));
        }
    }

    @Test public void forwardOnlyUsesVerifiedIntervalWithoutAuthorizingWatchSnooze() {
        for (int prior = 0; prior < 2; prior++) {
            var ring = PhoneRingWire.Event.ring(KEY, 100, 50, prior, 10, prior == 0, false);
            assertEquals(10, ring.wireSnoozeMinutes());
            assertEquals(0, ring.snoozeMinutes());
            assertFalse(ring.allowsAction("SNOOZE"));
        }
        assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 0, 10, false, false));
        assertDismissOnly(PhoneRingWire.Event.ring(KEY, 100, 50, 1, 10, null, false));
    }

    private static void assertDismissOnly(PhoneRingWire.Event event) {
        assertEquals(0, event.snoozeMinutes());
        assertEquals(0, event.wireSnoozeMinutes());
        assertFalse(event.allowsAction("SNOOZE"));
        assertTrue(event.allowsAction("DISMISS"));
    }
}
