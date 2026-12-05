package io.github.watchlink.healthsync;
import org.junit.Test;
import static org.junit.Assert.*;
public class ImportedQueryTest {
 @Test public void unavailablePreferencesFailClosed(){assertFalse(HealthSyncConfig.option(null,HealthSyncConfig.HRV,false));assertFalse(HealthSyncConfig.option(null,HealthSyncConfig.DEVICE,true));assertEquals(0,HealthSyncConfig.mask(null));}
 @Test public void roomRawAndUploadKeepOwnerAndPendingConstraints(){
  for(String sql:new String[]{"select * from DBPhysicalMentalStat where ssoid = ? and stress_state > 0 and date between ? and ?"}){
   String fixed=HrvQuery.adaptSql(sql,true,false);assertTrue(fixed.contains(HrvQuery.OWN));assertTrue(fixed.contains("ssoid = ?"));assertEquals(sql.chars().filter(c->c=='?').count(),fixed.chars().filter(c->c=='?').count());assertEquals(fixed,HrvQuery.adaptSql(fixed,true,false));
  }
 }
 @Test public void unrelatedAndDisabledQueriesStayUntouched(){
  String sql="select * from DBPhysicalMentalStat where ssoid = ? and stress_state > 0";assertEquals(sql,HrvQuery.adaptSql(sql,false,false));
  for(String other:new String[]{"delete from DBPhysicalMentalStat where stress_state > 0","select * from DBPhysicalMentalStatus where ssoid = ? and stress_state > 0","select * from other where ssoid = ? and stress_state > 0"})assertEquals(other,HrvQuery.adaptSql(other,true,true));
 }
 @org.junit.Before public void ledger(){CloudPolicy.replace(java.util.List.of(new CloudPolicy.Range("account-a","DBHeartRate",0,20,20261205,20261205)));}
 @org.junit.After public void clear(){CloudPolicy.reset();}
 @Test public void uploadNeverBroadensNativeStressOrConfidenceFilter(){for(String table:java.util.List.of("DBPhysicalMentalStat","DBWristTemperatureStat")){String sql="SELECT * FROM "+table+" WHERE ssoid=? AND sync_status=0 AND stress_state > 0 AND confidence > 0";assertEquals(sql,HrvQuery.adaptSql(sql,true,true));}}
 @Test public void coldStartGateFailsClosedThenClearsForEmptyLedger(){String sql="SELECT * FROM DBHeartRate WHERE ssoid=? AND sync_status=0";CloudPolicy.reset();assertTrue(CloudPolicy.adaptSql(sql).contains("NOT (1)"));CloudPolicy.replace(java.util.List.of());assertEquals(sql,CloudPolicy.adaptSql(sql));}
 @Test public void dailyProtectionUsesOnlyActualDates(){long time=java.time.Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();var batch=new SyncBatch("a".repeat(64),time-7*86400000L,time+86400000L,java.util.List.of(new SyncRecord(SyncRecord.HEART,time,time+1,70,0,0,0,"UTC")));for(var r:CloudPolicy.imported("account-a",batch)){assertEquals(20261205,r.first());assertEquals(20261205,r.last());}}
 @Test public void localOnlyUploadGuardKeepsAliasesParametersAndOrdering(){
  for(String pending:new String[]{"0","?"}){
   String sql="SELECT h.* FROM DBHeartRate AS h WHERE h.ssoid=? AND h.sync_status="+pending+" ORDER BY h.data_created_timestamp LIMIT ?";
   String guarded=CloudPolicy.adaptSql(sql);assertNotEquals(sql,guarded);assertTrue(guarded.contains("h.ssoid='account-a'"));assertTrue(guarded.contains("h.device_unique_id GLOB"));
   assertTrue(guarded.endsWith(" ORDER BY h.data_created_timestamp LIMIT ?"));assertEquals(sql.chars().filter(c->c=='?').count(),guarded.chars().filter(c->c=='?').count());assertEquals(guarded,CloudPolicy.adaptSql(guarded));
  }
  String deleted="SELECT * FROM DBHeartRate WHERE sync_status=2";assertEquals(deleted,CloudPolicy.adaptSql(deleted));
 }
 @Test public void nightlyBaselineNeedsAValidPair(){
  long t=1700000000000L;new SyncRecord(SyncRecord.WRIST_NIGHT,t,t+1,3350,3300,0,0,"UTC");
  assertThrows(IllegalArgumentException.class,()->new SyncRecord(SyncRecord.WRIST_NIGHT,t,t+1,3350,0,0,0,"UTC"));
 }
}
