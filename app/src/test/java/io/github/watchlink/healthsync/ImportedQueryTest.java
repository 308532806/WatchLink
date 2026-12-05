package io.github.watchlink.healthsync;
import org.junit.Test;
import static org.junit.Assert.*;
public class ImportedQueryTest {
 @Test public void roomRawAndUploadKeepOwnerAndPendingConstraints(){
  for(String sql:new String[]{"select * from DBPhysicalMentalStat where ssoid = ? and stress_state > 0 and date between ? and ?","select * from DBPhysicalMentalStat where ssoid = ? and sync_status = 0 and stress_state > 0"}){
   String fixed=HrvQuery.adaptSql(sql,true,false);assertTrue(fixed.contains(HrvQuery.OWN));assertTrue(fixed.contains("ssoid = ?"));assertEquals(sql.chars().filter(c->c=='?').count(),fixed.chars().filter(c->c=='?').count());assertEquals(fixed,HrvQuery.adaptSql(fixed,true,false));
  }
 }
 @Test public void unrelatedAndDisabledQueriesStayUntouched(){
  String sql="select * from DBPhysicalMentalStat where ssoid = ? and stress_state > 0";assertEquals(sql,HrvQuery.adaptSql(sql,false,false));
  for(String other:new String[]{"delete from DBPhysicalMentalStat where stress_state > 0","select * from DBPhysicalMentalStatus where ssoid = ? and stress_state > 0","select * from other where ssoid = ? and stress_state > 0"})assertEquals(other,HrvQuery.adaptSql(other,true,true));
 }
 @Test public void localOnlyUploadGuardKeepsAliasesParametersAndOrdering(){
  for(String pending:new String[]{"0","?"}){
   String sql="SELECT h.* FROM DBHeartRate AS h WHERE h.ssoid=? AND h.sync_status="+pending+" ORDER BY h.data_created_timestamp LIMIT ?";
   String guarded=CloudPolicy.adaptSql(sql);assertNotEquals(sql,guarded);assertTrue(guarded.contains("p.ssoid=h.ssoid"));assertTrue(guarded.contains("h.device_unique_id GLOB"));
   assertTrue(guarded.endsWith(" ORDER BY h.data_created_timestamp LIMIT ?"));assertEquals(sql.chars().filter(c->c=='?').count(),guarded.chars().filter(c->c=='?').count());assertEquals(guarded,CloudPolicy.adaptSql(guarded));
  }
  String deleted="SELECT * FROM DBHeartRate WHERE sync_status=2";assertEquals(deleted,CloudPolicy.adaptSql(deleted));
 }
 @Test public void nightlyBaselineNeedsAValidPair(){
  long t=1700000000000L;new SyncRecord(SyncRecord.WRIST_NIGHT,t,t+1,3350,3300,0,0,"UTC");
  assertThrows(IllegalArgumentException.class,()->new SyncRecord(SyncRecord.WRIST_NIGHT,t,t+1,3350,0,0,0,"UTC"));
 }
}
