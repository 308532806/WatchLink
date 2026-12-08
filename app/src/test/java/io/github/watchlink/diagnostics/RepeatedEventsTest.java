package io.github.watchlink.diagnostics;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class RepeatedEventsTest {
    @Test public void firstIsImmediateAndIdleTailFlushesAtTwoMinutes() {
        var events = new RepeatedEvents();
        assertEquals(List.of("READY"), events.accept("READY", 10));
        assertTrue(events.accept("READY", 20).isEmpty());
        assertTrue(events.accept("READY", 30).isEmpty());
        assertEquals(119980, events.nextDelay(30));
        assertTrue(events.drain(120009, false).isEmpty());
        assertEquals(List.of("READY repeated=2 window=120s"), events.drain(120010, false));
        assertEquals(Long.MAX_VALUE, events.nextDelay(120011));
        assertEquals(List.of("READY"), events.accept("READY", 120012));
    }
    @Test public void differentResultsAndSeveritiesDoNotMerge() {
        var events = new RepeatedEvents();
        assertEquals(1, events.accept("4 EVENT result=SUCCEEDED", 1).size());
        assertEquals(1, events.accept("5 EVENT result=FAILED", 2).size());
        assertEquals(1, events.accept("4 EVENT result=FAILED", 3).size());
    }
    @Test public void exportAndEvictionPreservePendingCounts() {
        var events = new RepeatedEvents();
        events.accept("A", 1); events.accept("A", 2);
        for (int i = 0; i < 63; i++) events.accept("B" + i, 3);
        assertEquals(List.of("A repeated=1 window=120s", "C"), events.accept("C", 4));
        events.accept("C", 5);
        assertEquals(List.of("C repeated=1 window=120s"), events.drain(6, true));
        assertTrue(events.drain(7, true).isEmpty());
    }
    @Test public void summarySurvivesExportSanitizationWithoutPrivateFields() {
        String summary = "MODULE_LOADED api=102 repeated=123 window=120s";
        assertEquals(summary, DiagnosticEvents.event(summary + " secret=private"));
        assertEquals("1700000000000 " + summary, DiagnosticEvents.read("1700000000000 " + summary).getFirst());
        assertEquals("MODULE_LOADED", DiagnosticEvents.event("MODULE_LOADED repeated=9999999 repeated=secret window=private"));
    }
}
