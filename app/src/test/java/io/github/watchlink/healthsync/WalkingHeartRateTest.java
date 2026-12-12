package io.github.watchlink.healthsync;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class WalkingHeartRateTest {
    private static final long START=1_700_000_000_000L, GAP=1_200_000L;
    private List<WalkingHeartRate.Minute> minutes(int count,int steps) {
        List<WalkingHeartRate.Minute> out=new ArrayList<>();for(int i=0;i<count;i++)out.add(new WalkingHeartRate.Minute(START+i*GAP,steps));return out;
    }
    private List<WalkingHeartRate.Beat> beats(int count,long offset) {
        List<WalkingHeartRate.Beat> out=new ArrayList<>();for(int i=0;i<count;i++)out.add(new WalkingHeartRate.Beat(START+i*GAP+offset,70+i));return out;
    }
    @Test public void averagesUniqueBeatsAndReturnsLatestTimestamp() {
        var r=WalkingHeartRate.compute(minutes(10,100),beats(10,0),List.of());
        assertNotNull(r);assertEquals(75,r.averageBpm());assertEquals(10,r.sampleCount());assertEquals(START+9*GAP,r.timestampMs());
    }
    @Test public void walkingStepBoundariesAreInclusive() {
        for(int steps:new int[]{60,140})assertNotNull(WalkingHeartRate.compute(minutes(10,steps),beats(10,0),List.of()));
        for(int steps:new int[]{59,141})assertNull(WalkingHeartRate.compute(minutes(10,steps),beats(10,0),List.of()));
    }
    @Test public void workoutStartInclusiveEndExclusive() {
        assertNull(WalkingHeartRate.compute(minutes(10,100),beats(10,0),List.of(new WalkingHeartRate.Workout(START,START+1))));
        assertNotNull(WalkingHeartRate.compute(minutes(10,100),beats(10,0),List.of(new WalkingHeartRate.Workout(START-60_000,START))));
    }
    @Test public void exerciseBeatAfterWalkingMinuteCannotMeetThreshold() {
        long last = START+9*GAP;
        var heart = new ArrayList<>(beats(9,0));
        heart.add(new WalkingHeartRate.Beat(last+120_000,170));
        var workout = List.of(new WalkingHeartRate.Workout(last+120_000,last+240_000));
        assertNull(WalkingHeartRate.compute(minutes(10,100),heart,workout));
        heart.add(new WalkingHeartRate.Beat(last+240_000,79));
        var result = WalkingHeartRate.compute(minutes(10,100),heart,workout);
        assertEquals(75,result.averageBpm());
        assertEquals(last+240_000,result.timestampMs());
    }
    @Test public void partialMinuteInWorkoutIsExcluded() {
        assertNull(WalkingHeartRate.compute(minutes(10,100),beats(10,0),
                List.of(new WalkingHeartRate.Workout(START+30_000,START+45_000))));
        assertNotNull(WalkingHeartRate.compute(minutes(10,100),beats(10,0),
                List.of(new WalkingHeartRate.Workout(START+60_000,START+90_000))));
    }
    @Test public void fiveMinuteBoundaryAndNearestTie() {
        for(long offset:new long[]{-300_000,300_000})assertNotNull(WalkingHeartRate.compute(minutes(10,100),beats(10,offset),List.of()));
        for(long offset:new long[]{-300_001,300_001})assertNull(WalkingHeartRate.compute(minutes(10,100),beats(10,offset),List.of()));
        var heart=new ArrayList<>(beats(10,-60_000));for(int i=0;i<10;i++)heart.add(new WalkingHeartRate.Beat(START+i*GAP+60_000,200));
        assertEquals(75,WalkingHeartRate.compute(minutes(10,100),heart,List.of()).averageBpm());
    }
    @Test public void selectsCloserFutureSample() {
        var heart=new ArrayList<>(beats(10,-120_000));for(int i=0;i<10;i++)heart.add(new WalkingHeartRate.Beat(START+i*GAP+60_000,100));
        assertEquals(100,WalkingHeartRate.compute(minutes(10,100),heart,List.of()).averageBpm());
    }
    @Test public void duplicateMinutesDoNotReachThreshold() {
        var steps=new ArrayList<>(minutes(9,100));steps.addAll(minutes(9,120));
        assertNull(WalkingHeartRate.compute(steps,beats(9,0),List.of()));
        steps.add(new WalkingHeartRate.Minute(START+9*GAP,100));
        assertEquals(10,WalkingHeartRate.compute(steps,beats(10,0),List.of()).sampleCount());
    }
    @Test public void emptyInsufficientAndInvalidHeartSamples() {
        assertNull(WalkingHeartRate.compute(null,List.of(),null));
        assertNull(WalkingHeartRate.compute(List.of(),null,null));
        assertNull(WalkingHeartRate.compute(minutes(9,100),beats(9,0),List.of()));
        var heart=new ArrayList<>(beats(9,0));heart.add(new WalkingHeartRate.Beat(START+9*GAP,39));heart.add(new WalkingHeartRate.Beat(START+10*GAP,221));
        assertNull(WalkingHeartRate.compute(minutes(11,100),heart,null));
    }
    @Test public void heartModesSurviveWireRoundTrip()throws Exception {
        List<SyncRecord> records=new ArrayList<>();for(int type:new int[]{0,1,3,4,5,6})records.add(new SyncRecord(SyncRecord.HEART,START,START+1,75,0,0,type,"UTC"));
        var batch=new SyncBatch("a".repeat(64),START,START+1,records);
        assertEquals(records,SyncBatch.decode(batch.encode()).records());
    }
}
