package io.github.watchlink.healthsync;

import java.util.*;

/** Presentation-independent estimate from observed walking minutes, never workout samples. */
public final class WalkingHeartRate {
    public record Minute(long startMs, int steps) {}
    public record Beat(long startMs, int bpm) {}
    public record Workout(long startMs, long endMs) {}
    public record Result(long timestampMs, int averageBpm, int sampleCount) {}
    private static final long WINDOW_MS = 300_000L;

    public static Result compute(List<Minute> minutes, List<Beat> heart, List<Workout> workouts) {
        if (minutes == null || heart == null) return null;
        TreeMap<Long, Integer> beats = new TreeMap<>();
        for (Beat beat : heart) if (beat != null && beat.bpm() >= 40 && beat.bpm() <= 220)
            beats.putIfAbsent(beat.startMs(), beat.bpm());
        TreeSet<Long> used = new TreeSet<>();
        long total = 0;
        for (Minute minute : minutes) {
            if (minute == null || minute.steps() < 60 || minute.steps() > 140) continue;
            if (workouts != null && workouts.stream().anyMatch(w -> w != null
                    && minute.startMs() >= w.startMs() && minute.startMs() < w.endMs())) continue;
            var before = beats.floorEntry(minute.startMs());
            var after = beats.ceilingEntry(minute.startMs());
            if (before != null && minute.startMs() - before.getKey() > WINDOW_MS) before = null;
            if (after != null && after.getKey() - minute.startMs() > WINDOW_MS) after = null;
            var nearest = before == null ? after : after == null ? before
                    : after.getKey() - minute.startMs() < minute.startMs() - before.getKey() ? after : before;
            if (nearest != null && used.add(nearest.getKey())) total += nearest.getValue();
        }
        return used.size() < 10 ? null : new Result(used.last(), (int)Math.round(total / (double)used.size()), used.size());
    }
    private WalkingHeartRate() {}
}
