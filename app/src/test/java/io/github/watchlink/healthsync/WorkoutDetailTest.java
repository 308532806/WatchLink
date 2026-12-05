package io.github.watchlink.healthsync;
import org.junit.Test;import static org.junit.Assert.*;import java.util.*;
public class WorkoutDetailTest {
 private static final long T=1700000000000L;
 @Test public void independentTimesAndUnitsStayIntact(){
  var r=WorkoutDetail.parse("tp=h-r;k=1700000000;v=80;\ntp=s-r;k=1700000001000;v=130;\ntp=alt;k=1700000002;v=-2.3;\ntp=rs;k=1700000002;v=25;",T,T+10000);
  assertFalse(r.aligned());assertEquals(T,r.series().get("heartRate").get(0).time());assertEquals(T+1000,r.series().get("frequency").get(0).time());assertEquals(-23,r.series().get("elevation").get(0).value(),0);assertEquals(400,r.series().get("pace").get(0).value(),0);assertEquals(2.5,r.speed(T+2000),0);assertEquals(0,r.speed(T+1500),0);
 }
 @Test public void invalidOrMissingSamplesNeverFabricatePoints(){var r=WorkoutDetail.parse("tp=h-r;k=0;v=90;\ntp=h-r;k=1700000000;v=NaN;\ntp=h-r;k=1700000100;v=80;\ntp=alt;k=1700000001;v=12.5;",T,T+5000);assertEquals(Set.of("elevation"),r.series().keySet());assertTrue(r.aligned());}
 @Test public void sourcePackedLapKeyUsesTenMetresAndDoesNotBecomeTimestamp(){var r=WorkoutDetail.parse("tp=p-m;k=10000050;v=600;\ntp=p-m;k=20000080;v=650;",T,T+1300000);assertEquals(2,r.laps().size());assertEquals(new WorkoutDetail.Lap(1000,600,600),r.laps().get(0));assertEquals("4,segType,duration,distance,pace,11,600,10000,600,11,650,10000,650",r.nativeColumns().get("seg"));}
 @Test public void workoutDetailsSurviveBoundedWireAndChangeContentHash()throws Exception{
  var d=WorkoutDetail.parse("tp=h-r;k=1700000000;v=80;",T,T+10000);var r=new WorkoutRecord(T,T+10000,999,10000,10,1,5,80,0,0,"UTC",WorkoutTrack.empty(),d,123,145);var b=new SyncBatch("a".repeat(64),T,T+10000,List.of(),List.of(r));assertEquals(b,SyncBatch.decode(b.encode()));assertEquals(35,WorkoutRecord.mode(r.sourceType()));assertEquals(123,SyncBatch.decode(b.encode()).workouts().get(0).averageCadence());
  assertNotEquals(b.contentHash(),new SyncBatch("a".repeat(64),T,T+10000,List.of(),List.of(new WorkoutRecord(T,T+10000,999,10000,10,1,5,80,0,0,"UTC"))).contentHash());
 }
 @Test public void nativeGzipRoundTripPreservesSparseColumns()throws Exception{String raw="{\"heartRate\":\"2,time,heartRate,1700000000000,80\"}";assertEquals(raw,SequenceCodec.ohealth(SequenceCodec.encodeOhealth(raw)));}
}
