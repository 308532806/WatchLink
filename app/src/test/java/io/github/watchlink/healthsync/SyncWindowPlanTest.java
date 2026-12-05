package io.github.watchlink.healthsync;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;
public class SyncWindowPlanTest {
 @Test public void busyWeekUsesEightHeartSlicesIncludingDst(){ZoneId zone=ZoneId.of("America/New_York");long now=ZonedDateTime.of(2026,11,3,12,0,0,0,zone).toInstant().toEpochMilli();var p=SyncWindowPlan.create(1<<SyncRecord.HEART,now,zone);assertEquals(8,p.size());for(int i=1;i<p.size();i++)assertEquals(p.get(i-1).until(),p.get(i).from());assertEquals(now,p.get(7).until());assertTrue(p.stream().anyMatch(w->w.until()-w.from()==25*3600000L));}
 @Test public void completeNinetyDayWorkoutWindow(){long now=Instant.parse("2026-12-05T03:00:00Z").toEpochMilli();var p=SyncWindowPlan.create(1<<HealthSyncConfig.WORKOUT_BIT,now,ZoneOffset.UTC);assertEquals(13,p.size());for(int i=1;i<p.size();i++)assertEquals(p.get(i-1).until(),p.get(i).from());assertEquals(now,p.get(12).until());}
 @Test public void fingerprintIgnoresWindowClockButDetectsDataCorrections()throws Exception{long t=1700000000000L;var r=new SyncRecord(SyncRecord.HEART,t,t+1,60,0,0,0,"UTC");SyncBatch a=new SyncBatch("a".repeat(64),t-100,t+100,List.of(r)),b=new SyncBatch(a.source(),a.from(),t+200,List.of(r));assertEquals(a.contentHash(),b.contentHash());assertNotEquals(a.contentHash(),new SyncBatch(a.source(),a.from(),a.until(),List.of(new SyncRecord(SyncRecord.HEART,t,t+1,61,0,0,0,"UTC"))).contentHash());}
}
