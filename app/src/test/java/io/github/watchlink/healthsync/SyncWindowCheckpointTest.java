package io.github.watchlink.healthsync;

import org.junit.Test;
import static org.junit.Assert.*;

public class SyncWindowCheckpointTest {
    @Test public void everyQuarterHourSourceCheckStillRequiresTargetReadbackAfterADay() {
        long first = 1_000;
        var state = SyncWindowCheckpoint.verified("digest", first);
        for (int i = 1; i < 96; i++) {
            long check = first + i * 900_000L;
            assertEquals("digest", state.knownForPull(check));
            state = state.unchangedAt(check);
            assertEquals(first, state.targetVerified());
            assertEquals(check, state.sourceChecked());
        }
        long deadline = first + 86_400_000L;
        assertEquals("", state.knownForPull(deadline));
        var repaired = SyncWindowCheckpoint.verified("digest", deadline);
        assertEquals("digest", repaired.knownForPull(deadline + 1));
    }

    @Test public void unknownOrFutureTargetVerificationForcesFullPull() {
        assertEquals("", new SyncWindowCheckpoint("old", 1000, 0).knownForPull(1001));
        assertEquals("", SyncWindowCheckpoint.verified("old", 1000).knownForPull(999));
    }
}
