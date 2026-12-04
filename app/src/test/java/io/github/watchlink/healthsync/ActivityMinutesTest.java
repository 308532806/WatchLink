package io.github.watchlink.healthsync;

import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class ActivityMinutesTest {
    private static final long T=Instant.parse("2026-12-04T15:59:00Z").toEpochMilli();
    private ActivityMinutes.Sample sample(long client,int type,long time,long value){return new ActivityMinutes.Sample(client,type,time,time+60000,value,0,"Asia/Shanghai");}
    @Test public void duplicateClientsDoNotMultiplyAndLatestRevisionCanDecrease() {
        var rows=ActivityMinutes.normalize(List.of(sample(1,2,T,90),sample(1,2,T,70),sample(2,2,T,70),sample(1,3,T,55),sample(1,4,T,3500)));
        assertEquals(1,rows.size());assertEquals(70,rows.get(0).value());assertEquals(55,rows.get(0).distance());assertEquals(3500,rows.get(0).calories());
    }
    @Test public void missingIntervalsRemainMissingAndMidnightUsesSourceZone() {
        var rows=ActivityMinutes.normalize(List.of(sample(1,2,T,50),sample(1,4,T+120000,2000)));
        assertEquals(2,rows.size());var totals=ActivityMinutes.totals(rows);
        assertArrayEquals(new long[]{50,0,0},totals.get(LocalDate.of(2026,12,4)));
        assertArrayEquals(new long[]{0,0,2000},totals.get(LocalDate.of(2026,12,5)));
    }
    @Test public void unsupportedIntervalsUnitsAndConflictingZonesAreRejected() {
        assertThrows(IllegalArgumentException.class,()->ActivityMinutes.normalize(List.of(new ActivityMinutes.Sample(1,2,T,T+30000,50,0,"UTC"))));
        assertThrows(IllegalArgumentException.class,()->ActivityMinutes.normalize(List.of(new ActivityMinutes.Sample(1,2,T,T+60000,50,1,"UTC"))));
        assertThrows(IllegalArgumentException.class,()->ActivityMinutes.normalize(List.of(sample(1,2,T,50),new ActivityMinutes.Sample(2,3,T,T+60000,30,0,"UTC"))));
    }
    @Test public void exerciseIntervalsJoinWithoutInventingStepsAndZeroRevisionsRemainRepresentable() {
        var rows=ActivityMinutes.normalize(List.of(sample(1,7,T,8),sample(2,7,T,8),sample(1,2,T+60000,40),sample(1,2,T+60000,0)));
        assertEquals(2,rows.size());assertEquals(1,rows.get(0).mode());assertEquals(0,rows.get(0).value());assertEquals(0,rows.get(1).value());
        assertThrows(IllegalArgumentException.class,()->ActivityMinutes.normalize(List.of(sample(1,7,T,99))));
    }
    @Test public void wireCarriesActualMinuteWithoutConfusingDailyActivity()throws Exception {
        var rows=ActivityMinutes.normalize(List.of(sample(1,2,T,50),sample(1,4,T,2000)));
        var batch=new SyncBatch("a".repeat(64),T,T+60000,rows);
        assertEquals(batch,SyncBatch.decode(batch.encode()));assertEquals(SyncRecord.ACTIVITY_MINUTE,rows.get(0).kind());
    }
}
