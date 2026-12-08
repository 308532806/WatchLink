package io.github.watchlink.healthsync;

import java.util.*;

/** Only encodes OPPO SleepAlgDataProcess's minute input. Scoring stays in OPPO's native library. */
public record SleepScoreInput(long start, String zone, short[] stages) {
    public static SleepScoreInput from(List<SleepTimeline.Night> nights) {
        // Unstaged naps have no raw DBSleepTable representation. They must not erase
        // the valid staged main night's score or be converted to invented stages.
        nights = nights.stream().filter(n -> n.unstagedMs() == 0).collect(java.util.stream.Collectors.toList());
        if (nights.isEmpty()) return null;
        long start = nights.stream().mapToLong(SleepTimeline.Night::start).min().orElseThrow();
        long end = nights.stream().mapToLong(SleepTimeline.Night::end).max().orElseThrow();
        long minutes = (end - start) / 60000;
        if (minutes <= 0 || minutes > 24 * 60) return null;
        short[] states = new short[(int) minutes]; // Native uses 0 for unobserved gaps.
        for (var night : nights) for (var r : night.stages()) {
            int state = SleepStages.toOHealth(r.value());
            short encoded = (short) (state == 4 ? 1 : state == 5 ? 4 : state);
            for (long t = r.start(); t < r.end(); t += 60000) {
                int i = (int) ((t - start) / 60000);
                if (i >= 0 && i < states.length) states[i] = encoded;
            }
        }
        return new SleepScoreInput(start, nights.get(0).zone(), states);
    }
}
