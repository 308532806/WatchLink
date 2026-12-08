package io.github.watchlink.diagnostics;

import org.junit.Test;
import static org.junit.Assert.*;

public class StartupWindowTest {
    @Test public void twoConfirmedEarlyCrashesTrip() {
        int first = StartupWindow.failures(0, true, true, 1000, 7000, 3000, true);
        assertEquals(1, first);
        assertEquals(StartupWindow.LIMIT, StartupWindow.failures(first, true, true, 8000, 14000, 9000, true));
    }
    @Test public void intentionalDeathUnknownDeathAndLateCrashDoNotTrip() {
        assertEquals(0, StartupWindow.failures(1, true, true, 1000, 7000, 3000, false));
        assertEquals(0, StartupWindow.failures(1, true, true, 1000, 7000, 0, true));
        assertEquals(0, StartupWindow.failures(1, true, true, 1000, 7000, 7001, true));
        assertEquals(0, StartupWindow.failures(1, true, true, 1000, 7000, 999, true));
    }
    @Test public void upgradeResetAndSurvivalBreakTheFailureStreak() {
        assertEquals(0, StartupWindow.failures(1, false, true, 1000, 7000, 2000, true));
        assertEquals(0, StartupWindow.failures(1, true, false, 1000, 7000, 2000, true));
    }
}
