package io.github.watchlink.healthsync;

import java.util.LinkedHashSet;
import java.util.List;

/** Native provider/seedling invalidation only; no health payloads or module process wakeups. */
public final class OHealthWidgetSignals {
    public record Plan(boolean refreshActivityCache, List<String> providerPaths,
                       boolean notifySelfSportWhenCacheSkipped, boolean broadcastSleepRefresh,
                       boolean broadcastWorkoutRefresh) {
        public Plan { providerPaths = List.copyOf(providerPaths); }
    }

    public static Plan forChangedMask(int changedMask) {
        if (changedMask == 0) return new Plan(false, List.of(), false, false, false);
        boolean activity = (changedMask & (1 << SyncRecord.ACTIVITY)) != 0;
        boolean heart = (changedMask & ((1 << SyncRecord.HEART) | (1 << SyncRecord.SLEEP))) != 0;
        boolean sleep = (changedMask & ((1 << SyncRecord.SLEEP) | (1 << SyncRecord.BREATH))) != 0;
        boolean mental = (changedMask & ((1 << SyncRecord.STRESS) | (1 << SyncRecord.HRV))) != 0;
        boolean workout = (changedMask & (1 << HealthSyncConfig.WORKOUT_BIT)) != 0;
        var paths = new LinkedHashSet<String>();
        if (activity) paths.addAll(List.of("assistantScreen/sport", "open/sportData", "brenno/sport",
                "open/weeklySteps", "open/stepDetail", "open/stepCheckin"));
        if (heart) paths.addAll(List.of("open/heartRate", "open/heartRateStat"));
        if (sleep) paths.addAll(List.of("open/sleepData", "open/sleepGrad"));
        if (mental) paths.addAll(List.of("open/physicalMental", "open/physicalMentalStat"));
        if (workout) paths.add("open/sportRecord");
        // StepDataObserverManager also refreshes non-step desktop/seedling content.
        return new Plan(activity, List.copyOf(paths), true, sleep, workout);
    }

    private OHealthWidgetSignals() {}
}
