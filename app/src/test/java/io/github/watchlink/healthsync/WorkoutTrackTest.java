package io.github.watchlink.healthsync;
import org.junit.Test;import static org.junit.Assert.*;import java.util.*;
public class WorkoutTrackTest {
 @Test public void nativeSpeedUsesSinglePrecisionButOtherGpsColumnsStayStrict(){
  double expected = 1000d / 3;
  double decoded = Double.parseDouble(Float.toString((float)expected));
  assertTrue(OHealthWorkoutFiles.sameValue("gps",9,expected,decoded));
  assertFalse(OHealthWorkoutFiles.sameValue("gps",4,expected,Math.nextUp((float)expected)));
  assertFalse(OHealthWorkoutFiles.sameValue("gps",6,120,120.000005));
  assertFalse(OHealthWorkoutFiles.sameValue("gps",0,1800000000000L,1800000000001L));
  assertFalse(OHealthWorkoutFiles.sameValue("gps",4,expected,Double.NaN));
 }
 @Test public void legacyVendorDeclaresCoordinatesWithoutGuessingLocation(){assertEquals("GCJ02",WorkoutTrack.coordinate("","AMAP",false));assertEquals("WGS84",WorkoutTrack.coordinate("","GOOGLE",false));assertEquals("",WorkoutTrack.coordinate("","HMS",false));assertEquals("",WorkoutTrack.coordinate("","AMAP",true));assertEquals("WGS84",WorkoutTrack.coordinate("WGS84","AMAP",true));}
 @Test public void cloudLocationTimestampLivesInKeyWithZeroTime(){long t=1800000000000L;var track=WorkoutTrack.parse("tp=lbs;k=1800000000;lat=30;lon=120;alt=5;t=0;\ntp=lbs;k=1800000001000;lat=30.1;lon=120.1;alt=5;t=0;","WGS84",t,t+3000);assertEquals(2,track.points().size());assertEquals(t+1000,track.points().get(1).time());}
 @Test public void timestampsAndCoordinateSystemArePreserved()throws Exception {
  long t=1800000000000L;var track=WorkoutTrack.parse("tp=lbs;k=0;lat=30;lon=120;alt=5;t=1800000000;\ntp=lbs;k=1;lat=30.1;lon=120.1;alt=5;t=1800000001000;\ntp=lbs;k=2;lat=90;lon=0;t=1800000002;","GCJ02",t,t+3000);
  assertEquals(2,track.points().size());assertEquals(t+1000,track.points().get(1).time());assertEquals("GCJ02",track.coordinate());
  var r=new WorkoutRecord(t,t+3000,258,3000,4,0,0,0,0,0,"UTC",track);var batch=new SyncBatch("a".repeat(64),t,t+3000,List.of(),List.of(r));assertEquals(batch,SyncBatch.decode(batch.encode()));
 }
 @Test public void unknownCoordinatesAndMissingTimestampAreNotInvented(){assertTrue(WorkoutTrack.parse("tp=lbs;k=0;lat=30;lon=120;","WGS84",1,1000).points().isEmpty());assertTrue(WorkoutTrack.parse("anything","",1,1000).points().isEmpty());}
 @Test public void commonModesMatchNativeConstants(){assertEquals(2,WorkoutRecord.mode(258));assertEquals(10,WorkoutRecord.mode(264));assertEquals(3,WorkoutRecord.mode(259));assertEquals(7,WorkoutRecord.mode(262));assertEquals(809,WorkoutRecord.mode(266));assertEquals(31,WorkoutRecord.mode(129));assertEquals(908,WorkoutRecord.mode(283));}
}
