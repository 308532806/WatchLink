package io.github.watchlink.diagnostics;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bounded process-local folding; callers supply monotonic time and serialize access. */
public final class RepeatedEvents {
    public static final long WINDOW_MS = 120_000L;
    private static final int CAPACITY = 64;
    private final LinkedHashMap<String, Bucket> buckets = new LinkedHashMap<>();
    private static final class Bucket {
        final long start;
        int repeats;
        Bucket(long now) { start = now; }
    }

    public List<String> accept(String event, long now) {
        List<String> out = drain(now, false);
        Bucket old = buckets.get(event);
        if (old != null) {
            old.repeats = Math.min(999999, old.repeats + 1);
            return out;
        }
        if (buckets.size() == CAPACITY) {
            var oldest = buckets.entrySet().iterator().next();
            summary(out, oldest.getKey(), oldest.getValue());
            buckets.remove(oldest.getKey());
        }
        buckets.put(event, new Bucket(now));
        out.add(event);
        return out;
    }

    public List<String> drain(long now, boolean all) {
        List<String> out = new ArrayList<>();
        Iterator<Map.Entry<String, Bucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Bucket bucket = entry.getValue();
            if (all || now < bucket.start || now - bucket.start >= WINDOW_MS) {
                summary(out, entry.getKey(), bucket);
                it.remove();
            }
        }
        return out;
    }

    public long nextDelay(long now) {
        long delay = Long.MAX_VALUE;
        for (Bucket b : buckets.values()) if (b.repeats > 0) {
            delay = Math.min(delay, Math.max(1, WINDOW_MS - (now - b.start)));
        }
        return delay;
    }

    private static void summary(List<String> out, String event, Bucket bucket) {
        if (bucket.repeats > 0) out.add(event + " repeated=" + bucket.repeats + " window=120s");
    }
}
