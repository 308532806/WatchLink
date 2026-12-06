package io.github.watchlink.healthsync;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class SleepScoreInputTest {
    private static final long START=java.time.Instant.parse("2026-10-03T22:00:00Z").toEpochMilli();
    private static SyncRecord stage(int minute,int length,int value){return new SyncRecord(SyncRecord.SLEEP,START+minute*60000L,START+(minute+length)*60000L,value,0,0,0,"UTC");}
    @Test public void matchesNativeStageEncodingWithoutChangingOriginalRecords(){
        var records=List.of(stage(0,1,4),stage(1,1,3),stage(2,1,5),stage(3,1,2));
        var input=SleepScoreInput.from(SleepTimeline.normalize(records));
        assertNotNull(input);assertArrayEquals(new short[]{1,2,3,4},input.stages());
        assertEquals(START,input.start());assertEquals(4,records.get(0).value());
    }
    @Test public void unknownGapsNeverBecomeLightSleep(){
        var input=SleepScoreInput.from(SleepTimeline.normalize(List.of(stage(0,1,4),stage(3,1,3))));
        assertArrayEquals(new short[]{1,0,0,2},input.stages());
    }
    @Test public void unstagedNapDoesNotSuppressStagedMainNight(){
        var input=SleepScoreInput.from(SleepTimeline.normalize(List.of(stage(0,360,3),stage(800,40,6))));
        assertNotNull(input);assertEquals(360,input.stages().length);
    }
    @Test public void emptyOrUnstagedSleepHasNoInventedScoreInput(){
        assertNull(SleepScoreInput.from(List.of()));
        assertNull(SleepScoreInput.from(SleepTimeline.normalize(List.of(stage(0,45,6)))));
    }
}
