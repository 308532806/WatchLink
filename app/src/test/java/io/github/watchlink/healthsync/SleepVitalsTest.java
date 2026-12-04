package io.github.watchlink.healthsync;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class SleepVitalsTest {
    private static final long T=1796306400000L;
    private SyncRecord row(int kind,long start,long end,long value,int mode){return new SyncRecord(kind,start,end,value,0,0,mode,"Asia/Shanghai");}
    @Test public void awakeGapsRestingHeartAndDuplicateSamplesDoNotSkewRange() {
        var stages=List.of(row(7,T,T+360000,0,0),row(5,T,T+120000,3,0),row(5,T+120000,T+180000,2,0),row(5,T+240000,T+360000,4,0));
        var points=List.of(row(2,T+1000,T+2000,60,0),row(2,T+1000,T+2000,60,0),row(2,T+130000,T+131000,120,0),row(2,T+200000,T+201000,150,0),row(2,T+250000,T+251000,70,0),row(2,T+260000,T+261000,50,6));
        var stats=SleepVitals.summarize(stages,points,List.of());assertEquals(1,stats.size());assertEquals(65,stats.get(0).value());assertEquals(60,stats.get(0).distance());assertEquals(70,stats.get(0).calories());assertEquals(1,stats.get(0).mode());
    }
    @Test public void reportAverageRemainsAuthoritativeWithoutInventingExtrema() {
        var stages=List.of(row(7,T,T+360000,0,0),row(5,T,T+360000,3,0));
        var points=List.of(row(8,T+1000,T+1001,30,0));
        var report=row(15,T,T+360000,50,0);
        var actual=SleepVitals.summarize(stages,points,List.of(report));assertEquals(List.of(report),actual);
    }
    @Test public void napAndNightDoNotMixAndSleepEndIsExclusive() {
        var stages=List.of(row(7,T,T+120000,0,0),row(5,T,T+120000,3,0),row(7,T+3600000,T+3720000,0,0),row(5,T+3600000,T+3720000,6,0));
        var actual=SleepVitals.summarize(stages,List.of(row(3,T+1,T+2,98,10),row(3,T+120000,T+120001,60,10),row(3,T+3600001,T+3600002,95,10)),List.of());
        assertEquals(2,actual.size());assertEquals(98,actual.get(0).value());assertEquals(95,actual.get(1).value());
    }
    @Test public void missingDataDoesNotCreateZeroValuedVital() {
        assertTrue(SleepVitals.summarize(List.of(row(5,T,T+60000,4,0)),List.of(),List.of()).isEmpty());
    }
}
