package io.github.watchlink.healthsync;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class HrvImportTest {
    private static SyncRecord point(long at, int value) {
        return new SyncRecord(SyncRecord.HRV, at, at + 1, value, 0, 0, 0, "UTC");
    }

    @Test public void conflictsSkipOnlyTheOccupiedTimestamp() throws Exception {
        var first = point(100, 20);
        var occupied = point(200, 150);
        var last = point(300, 40);
        var sleep = new SyncRecord(SyncRecord.SLEEP_HRV, 100, 300, 35, 0, 0, 0, "UTC");
        List<SyncRecord> written = new ArrayList<>();
        var result = HrvImport.write(List.of(first, occupied, last, sleep), t -> t == 200, written::addAll);
        assertEquals(List.of(first, last), written);
        assertEquals(List.of(first, last, sleep), result.summaryRecords());
        assertEquals(1, result.skipped());
        assertEquals(30, HrvStats.summarize(result.summaryRecords(), ZoneOffset.UTC).get(0).average());
    }

    @Test public void finalBatchReadbackFailurePropagates() {
        List<SyncRecord> points = new ArrayList<>();
        for (int i = 1; i <= 257; i++) points.add(point(i, 30));
        List<Integer> sizes = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> HrvImport.write(points, t -> false, batch -> {
            sizes.add(batch.size());
            if (batch.size() == 1) throw new IllegalStateException("HRV_READBACK_MISMATCH");
        }));
        assertEquals(List.of(256, 1), sizes);
    }
}
