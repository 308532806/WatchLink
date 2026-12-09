package io.github.watchlink.xposed;

import android.content.SharedPreferences;
import io.github.watchlink.validation.DailyAlarmWire;

/** Accessed on the single Health delivery worker. Only random run tokens and elapsed times are stored. */
final class TimerDispatchHistory {
    private static final int MAX_RECENT = 128;

    static boolean claim(SharedPreferences prefs, String run, long elapsed) {
        var editor = prefs.edit();
        int recent = 0;
        for (var entry : prefs.getAll().entrySet()) {
            if (entry.getValue() instanceof Long at && elapsed >= at && elapsed - at < DailyAlarmWire.MAX_WINDOW) {
                if (entry.getKey().equals(run)) return false;
                recent++;
            } else editor.remove(entry.getKey());
        }
        return recent < MAX_RECENT && editor.putLong(run, elapsed).commit();
    }

    private TimerDispatchHistory() {}
}
