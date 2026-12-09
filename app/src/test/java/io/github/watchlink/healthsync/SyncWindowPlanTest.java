package io.github.watchlink.healthsync;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;
public class SyncWindowPlanTest {
 @Test public void busyWeekUsesEightHeartSlicesIncludingDst(){ZoneId zone=ZoneId.of("America/New_York");long now=ZonedDateTime.of(2026,11,3,12,0,0,0,zone).toInstant().toEpochMilli();var p=SyncWindowPlan.create(1<<SyncRecord.HEART,now,zone);assertEquals(8,p.size());for(int i=1;i<p.size();i++)assertEquals(p.get(i-1).until(),p.get(i).from());assertEquals(now,p.get(7).until());assertTrue(p.stream().anyMatch(w->w.until()-w.from()==25*3600000L));}
 @Test public void completeNinetyDayWorkoutWindow(){long now=Instant.parse("2026-12-05T03:00:00Z").toEpochMilli();var p=SyncWindowPlan.create(1<<HealthSyncConfig.WORKOUT_BIT,now,ZoneOffset.UTC);assertEquals(13,p.size());for(int i=1;i<p.size();i++)assertEquals(p.get(i-1).until(),p.get(i).from());assertEquals(now,p.get(12).until());}
 @Test public void fingerprintIgnoresWindowClockButDetectsDataCorrections()throws Exception{long t=1700000000000L;var r=new SyncRecord(SyncRecord.HEART,t,t+1,60,0,0,0,"UTC");SyncBatch a=new SyncBatch("a".repeat(64),t-100,t+100,List.of(r)),b=new SyncBatch(a.source(),a.from(),t+200,List.of(r));assertEquals(a.contentHash(),b.contentHash());assertNotEquals(a.contentHash(),new SyncBatch(a.source(),a.from(),a.until(),List.of(new SyncRecord(SyncRecord.HEART,t,t+1,61,0,0,0,"UTC"))).contentHash());}
 @Test public void aPausedCycleResumesSplitChildrenAndTheRecentTailBeforeMoreHistory() {
     long now=Instant.parse("2026-12-05T03:00:00Z").toEpochMilli();
     int mask=(1<<SyncRecord.HEART)|(1<<HealthSyncConfig.ECG_BIT);
     var recent=SyncWindowPlan.create(mask,now,ZoneOffset.UTC);
     var queue=new ArrayDeque<>(recent);
     var history=new SyncHistory("a".repeat(64),now-120L*86400000);
     queue.addAll(history.pending(mask,now,ZoneOffset.UTC,w->false));
     var children=queue.removeFirst().split();
     queue.addFirst(children.get(1));  // Budget ends immediately after the left child.
     var expected=List.copyOf(queue);
     List<SyncWindowPlan.Window> visited=new ArrayList<>();
     // Each continuation (including after process recreation) gets just one window.
     while(!queue.isEmpty()) {
         var restored=SyncWindowPlan.loadRemaining(SyncWindowPlan.saveRemaining(queue),now+1);
         queue=new ArrayDeque<>(restored);
         visited.add(queue.removeFirst());
     }
     assertEquals(expected,visited);
     assertTrue(visited.contains(recent.get(recent.size()-1)));
     assertEquals(children.get(1),visited.get(0));
 }
 @Test public void staleFutureOrUnreadableQueueRestartsPlanning() {
     assertTrue(SyncWindowPlan.loadRemaining("2 100 101 2:day",99).isEmpty());
     assertTrue(SyncWindowPlan.loadRemaining("damaged",200).isEmpty());
     int sleep = (1 << SyncRecord.SLEEP) | (1 << SyncRecord.BREATH);
     assertTrue(SyncWindowPlan.loadRemaining(sleep + " 100 101 " + sleep + ":2026-12-02:2026-12-10:L",200).isEmpty());
     assertEquals(1, SyncWindowPlan.loadRemaining(sleep + " 100 101 history:" + sleep + ":2026-12-01:2026-12-02",200).size());
 }
}
