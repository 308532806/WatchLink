package io.github.watchlink.healthsync;

import java.time.*;
import java.util.*;

/** Huawei's actual minute intervals, never a distribution synthesized from a day total. */
public final class ActivityMinutes {
    public record Sample(long client,int type,long start,long end,long value,int unit,String zone) {}
    /** Quarantine a malformed minute as a whole so a missing component cannot zero
     * an earlier valid value when the rest of that row is written to OPPO. */
    static final class Window {
        private final Map<Long,List<Sample>> samples = new TreeMap<>();
        private final Set<Long> invalid = new HashSet<>();
        void add(Sample row) { samples.computeIfAbsent(row.start(), k -> new ArrayList<>()).add(row); }
        void reject(long start) { invalid.add(start); }
        int skipped() { return invalid.size(); }
        List<SyncRecord> records() {
            List<SyncRecord> result = new ArrayList<>();
            for (var entry : samples.entrySet()) {
                if (invalid.contains(entry.getKey())) continue;
                try { result.addAll(normalize(entry.getValue())); }
                catch (IllegalArgumentException | DateTimeException malformed) { reject(entry.getKey()); }
            }
            return result;
        }
    }
    /** Huawei daily totals are keyed by yyyyMMdd. Determine window membership using the
     * planner's calendar, then preserve the source date and offset for OPPO. */
    static ZoneId aggregateZone(ZoneId[] zones, ZoneId phone) {
        // A merged account day may include revisions from different zones. There is
        // no unique source offset in that case. Keep the date on the phone calendar.
        ZoneId source = zones[0];
        for (ZoneId zone : zones) if (zone == null || !zone.equals(source)) return phone;
        return source;
    }
    static SyncRecord day(LocalDate date, ZoneId source, ZoneId phone, long from, long until,
                          long now, long[] values) {
        long owner = date.atStartOfDay(phone).toInstant().toEpochMilli();
        if (owner < from || owner >= until || Arrays.stream(values).anyMatch(v -> v < 0)) return null;
        long start = date.atStartOfDay(source).toInstant().toEpochMilli();
        long end = Math.min(now, date.plusDays(1).atStartOfDay(source).toInstant().toEpochMilli());
        if (start >= end) return null;
        return new SyncRecord(SyncRecord.ACTIVITY, start, end, values[0], values[1], values[2], 0, source.getId());
    }
    public static List<SyncRecord> normalize(List<Sample> input) {
        Map<String,Sample> latest=new LinkedHashMap<>();
        for(var s:input) {
            if((s.type()<2||s.type()>4)&&s.type()!=7||s.unit()!=0||s.start()<=0||s.start()%60000!=0||s.end()-s.start()!=60000||s.value()<0)
                throw new IllegalArgumentException("ACTIVITY_MINUTE_CONTRACT");
            if(s.type()==7&&!Set.of(0L,1L,2L,3L,6L,7L,8L).contains(s.value()))throw new IllegalArgumentException("ACTIVITY_INTENSITY_CONTRACT");
            ZoneId.of(s.zone());latest.put(s.client()+":"+s.type()+":"+s.start(),s);
        }
        Map<Long,long[]> values=new TreeMap<>();Map<Long,String> zones=new HashMap<>();
        for(var s:latest.values()) {
            if(zones.containsKey(s.start())&&!zones.get(s.start()).equals(s.zone()))throw new IllegalArgumentException("ACTIVITY_MINUTE_ZONE_CONFLICT");
            zones.put(s.start(),s.zone());long[] v=values.computeIfAbsent(s.start(),t->new long[4]);
            // Multiple client entries for the same physical watch do not add another copy of a minute.
            int index=s.type()==7?3:s.type()-2;long value=s.type()==7?(s.value()>0?1:0):s.value();v[index]=Math.max(v[index],value);
        }
        List<SyncRecord> result=new ArrayList<>();
        for(var e:values.entrySet()) {long[] v=e.getValue();
            result.add(new SyncRecord(SyncRecord.ACTIVITY_MINUTE,e.getKey(),e.getKey()+60000,v[0],v[1],v[2],(int)v[3],zones.get(e.getKey())));
        }
        return List.copyOf(result);
    }
    public static Map<LocalDate,long[]> totals(List<SyncRecord> records) {
        return totals(records, null);
    }
    static Map<LocalDate,long[]> totals(List<SyncRecord> records, ZoneId target) {
        Map<LocalDate,long[]> result=new TreeMap<>();
        for(var r:records)if(r.kind()==SyncRecord.ACTIVITY_MINUTE){LocalDate day=Instant.ofEpochMilli(r.start()).atZone(target == null ? ZoneId.of(r.zone()) : target).toLocalDate();long[] v=result.computeIfAbsent(day,d->new long[3]);v[0]=Math.addExact(v[0],r.value());v[1]=Math.addExact(v[1],r.distance());v[2]=Math.addExact(v[2],r.calories());}
        return result;
    }
    /** Native daily aggregates retain the largest value. Never feed a conflicting
     * component into that merge, or synthesize a zero for it. */
    static boolean conflicts(SyncRecord minute, SyncRecord day, long[] total) {
        return minute.value() > 0 && total[0] > day.value()
                || minute.distance() > 0 && total[1] > day.distance()
                || minute.calories() > 0 && total[2] > day.calories();
    }
    private ActivityMinutes(){}
}
