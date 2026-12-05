package io.github.watchlink.healthsync;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class OHealthWidgetSignalsTest {
    private static final List<String> ACTIVITY = List.of("assistantScreen/sport", "open/sportData",
            "brenno/sport", "open/weeklySteps", "open/stepDetail", "open/stepCheckin");
    private static final List<String> HEART = List.of("open/heartRate", "open/heartRateStat");
    private static final List<String> SLEEP = List.of("open/sleepData", "open/sleepGrad");
    private static final List<String> MENTAL = List.of("open/physicalMental", "open/physicalMentalStat");
    private static final List<String> WORKOUT = List.of("open/sportRecord");

    private static void check(int mask, List<String> paths, boolean activity, boolean self,
                              boolean sleep, boolean workout) {
        var plan = OHealthWidgetSignals.forChangedMask(mask);
        assertEquals(paths, plan.providerPaths());
        assertEquals(paths.size(), new HashSet<>(plan.providerPaths()).size());
        assertEquals(activity, plan.refreshActivityCache());
        assertEquals(self, plan.notifySelfSportWhenCacheSkipped());
        assertEquals(sleep, plan.broadcastSleepRefresh());
        assertEquals(workout, plan.broadcastWorkoutRefresh());
    }

    @Test public void noChangeDoesNotSignalAnything() {
        check(0, List.of(), false, false, false, false);
    }
    @Test public void activityRefreshesCacheAndEveryStepEndpoint() {
        check(1 << SyncRecord.ACTIVITY, ACTIVITY, true, true, false, false);
    }
    @Test public void heartAloneStillWakesDesktopAndSeedlingObservers() {
        check(1 << SyncRecord.HEART, HEART, false, true, false, false);
    }
    @Test public void sleepAlsoRefreshesItsDerivedHeartRate() {
        var paths = new ArrayList<>(HEART); paths.addAll(SLEEP);
        check(1 << SyncRecord.SLEEP, paths, false, true, true, false);
    }
    @Test public void breathRefreshesSleepWithoutClaimingHeartChanges() {
        check(1 << SyncRecord.BREATH, SLEEP, false, true, true, false);
    }
    @Test public void stressRefreshesMentalEndpoints() {
        check(1 << SyncRecord.STRESS, MENTAL, false, true, false, false);
    }
    @Test public void hrvRefreshesMentalEndpoints() {
        check(1 << SyncRecord.HRV, MENTAL, false, true, false, false);
    }
    @Test public void workoutSignalsRecordCards() {
        check(1 << HealthSyncConfig.WORKOUT_BIT, WORKOUT, false, true, false, true);
    }
    @Test public void combinedChangesHaveStableOrderAndNoDuplicatePaths() {
        int mask = 0;
        for (int bit : new int[]{SyncRecord.ACTIVITY, SyncRecord.HEART, SyncRecord.SLEEP,
                SyncRecord.BREATH, SyncRecord.STRESS, SyncRecord.HRV, HealthSyncConfig.WORKOUT_BIT}) mask |= 1 << bit;
        var paths = new ArrayList<>(ACTIVITY);
        paths.addAll(HEART); paths.addAll(SLEEP); paths.addAll(MENTAL); paths.addAll(WORKOUT);
        check(mask, paths, true, true, true, true);
    }
    @Test public void otherHealthChangesOnlyWakeTheSharedObserver() {
        for (int bit : new int[]{SyncRecord.OXYGEN, SyncRecord.WRIST, HealthSyncConfig.SCALE_BIT, HealthSyncConfig.ECG_BIT})
            check(1 << bit, List.of(), false, true, false, false);
    }
    @Test public void plansDefensivelyCopyTheirPaths() {
        var input = new ArrayList<>(HEART);
        var plan = new OHealthWidgetSignals.Plan(false, input, true, false, false);
        input.clear();
        assertEquals(HEART, plan.providerPaths());
        assertThrows(UnsupportedOperationException.class, () -> plan.providerPaths().add("self/sport"));
    }
}
