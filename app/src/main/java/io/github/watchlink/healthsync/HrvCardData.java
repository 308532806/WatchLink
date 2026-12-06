package io.github.watchlink.healthsync;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** A single local day's actual HRV samples, bounded for the home-card renderer. */
public final class HrvCardData {
    /** HrvDayViewPager configures the native renderer's gap in MINUTE units. */
    public static final float GAP_MINUTES = 180f;
    public static final int MAX_PREVIEW_POINTS = 192;
    public record Point(long time, int value) {}
    public record Day(long start, long end, long latest, int average, int lastValue, List<Point> points) {}
    public record Range(long start, long end) {}
    public static Range previewRange(Day day) {
        // Keep the same midnight-to-midnight timeline as the other native home cards.
        return new Range(day.start,day.end);
    }
    public static Day latestDay(List<Point> input, ZoneId zone, long now) {
        TreeMap<Long, Point> unique = new TreeMap<>();
        for (Point p : input) if (p.time > 0 && p.time <= now && p.value > 0 && p.value <= 200)
            unique.put(p.time, p);
        if (unique.isEmpty()) return null;
        long latest = unique.lastKey();
        var date = Instant.ofEpochMilli(latest).atZone(zone).toLocalDate();
        long start = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        List<Point> day = new ArrayList<>(unique.tailMap(start).values());
        int average = (int) Math.round(day.stream().mapToLong(Point::value).average().orElseThrow());
        if(day.size()<=MAX_PREVIEW_POINTS)
            return new Day(start,end,latest,average,unique.get(latest).value,List.copyOf(day));
        // Time buckets keep dense and sparse portions equally represented. Retain their
        // first/last readings as well as extrema so sampling cannot create false long gaps
        // or bridge a real gap that the native HRV detail chart would leave disconnected.
        TreeMap<Long, Point> preview = new TreeMap<>();
        int buckets=MAX_PREVIEW_POINTS/4, cursor=0;
        for (int i = 0; i < buckets; i++) {
            long boundary=start+(end-start)*(i+1)/buckets;
            if(cursor==day.size()||day.get(cursor).time>=boundary)continue;
            Point first=day.get(cursor), last=first, min=first, max=first;
            while(cursor<day.size()&&day.get(cursor).time<boundary) {
                Point p = day.get(cursor++);last=p;
                if (p.value < min.value) min = p;
                if (p.value > max.value) max = p;
            }
            preview.put(first.time,first);preview.put(last.time,last);
            preview.put(min.time, min); preview.put(max.time, max);
        }
        return new Day(start, end, latest, average, unique.get(latest).value, List.copyOf(preview.values()));
    }
    private HrvCardData() {}
}
