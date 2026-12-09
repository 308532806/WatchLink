package io.github.watchlink.healthsync;

import java.util.ArrayList;
import java.util.List;

/** Only accepted daytime samples contribute to this device's day statistics. */
final class HrvImport {
    @FunctionalInterface interface Ownership { boolean heldByAnotherDevice(long timestamp) throws Exception; }
    @FunctionalInterface interface Writer { void writeAndVerify(List<SyncRecord> samples) throws Exception; }

    record Result(List<SyncRecord> summaryRecords, int skipped) {}

    static Result write(List<SyncRecord> records, Ownership ownership, Writer writer) throws Exception {
        List<SyncRecord> summary = new ArrayList<>();
        List<SyncRecord> batch = new ArrayList<>(256);
        int skipped = 0;
        for (SyncRecord record : records) {
            if (record.kind() == SyncRecord.SLEEP_HRV) {
                summary.add(record);
                continue;
            }
            if (record.kind() != SyncRecord.HRV) continue;
            if (ownership.heldByAnotherDevice(record.start())) {
                skipped++;
                continue;
            }
            summary.add(record);
            batch.add(record);
            if (batch.size() == 256) {
                writer.writeAndVerify(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) writer.writeAndVerify(batch);
        return new Result(summary, skipped);
    }

    private HrvImport() {}
}
