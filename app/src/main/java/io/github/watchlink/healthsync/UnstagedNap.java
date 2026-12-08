package io.github.watchlink.healthsync;

import java.util.*;

/** A measured interval with no inferred sleep stages. Times are milliseconds, duration is minutes. */
public record UnstagedNap(long start, long end, int minutes) {
    public boolean valid() {
        return start > 0 && end > start && end - start <= 24L * 3600000
                && minutes > 0 && minutes <= (end - start + 59999) / 60000;
    }
    public boolean overlaps(long from, long until) { return start < until && from < end; }
    public static List<UnstagedNap> distinct(Collection<UnstagedNap> input) {
        List<UnstagedNap> result = new ArrayList<>();
        input.stream().filter(UnstagedNap::valid).sorted(Comparator.comparingLong(UnstagedNap::start))
                .forEach(n -> { if (result.stream().noneMatch(p -> n.overlaps(p.start, p.end))) result.add(n); });
        return List.copyOf(result);
    }
}
