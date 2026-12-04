package io.github.watchlink.healthsync;

import java.time.*;
import java.util.*;

/** Daily arithmetic RMSSD summaries; does not infer stress, baselines or sleep HRV. */
public final class HrvStats {
    public record Day(int date,int average,int minimum,int maximum,int count) {}
    public static List<Day> summarize(List<SyncRecord> records,ZoneId targetZone) {
        Map<Long,SyncRecord> points=new TreeMap<>();
        for(var r:records)if(r.kind()==SyncRecord.HRV) {
            // Point timestamps are absolute. Group in the target UI timezone without shifting the instant.
            var prior=points.putIfAbsent(r.start(),r);
            if(prior!=null&&prior.value()!=r.value())throw new IllegalArgumentException("HRV_TIMESTAMP_CONFLICT");
        }
        Map<Integer,IntSummaryStatistics> days=new TreeMap<>();
        for(var r:points.values()) {
            LocalDate d=Instant.ofEpochMilli(r.start()).atZone(targetZone).toLocalDate();
            int key=d.getYear()*10000+d.getMonthValue()*100+d.getDayOfMonth();
            days.computeIfAbsent(key,k->new IntSummaryStatistics()).accept((int)r.value());
        }
        List<Day> result=new ArrayList<>();
        for(var e:days.entrySet()) { var v=e.getValue(); result.add(new Day(e.getKey(),(int)Math.round(v.getAverage()),v.getMin(),v.getMax(),(int)v.getCount())); }
        return result;
    }
    private HrvStats() {}
}
