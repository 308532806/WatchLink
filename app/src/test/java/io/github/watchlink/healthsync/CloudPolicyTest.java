package io.github.watchlink.healthsync;

import java.time.LocalDate;
import java.util.*;
import org.junit.Test;
import org.junit.After;
import static org.junit.Assert.*;

public class CloudPolicyTest {
    private CloudPolicy.Range day(String account,int first,int last){return new CloudPolicy.Range(account,"DBSportDataStat",1,2,first,last);}
    @After public void reset(){CloudPolicy.reset();}
    @Test public void joinsCalendarBoundariesAndOverlapButNeverGaps(){
        var result=CloudPolicy.compact(List.of(day("a",20270101,20270101),day("a",20261230,20261231),day("a",20261231,20261231),day("a",20270103,20270103),day("b",20270102,20270102)));
        assertEquals(3,result.size());assertEquals(20261230,result.get(0).first());assertEquals(20270101,result.get(0).last());
        assertEquals(1,CloudPolicy.compact(List.of(day("a",20260228,20260228),day("a",20260301,20260301))).size());
        assertEquals(2,CloudPolicy.compact(List.of(day("a",20240228,20240228),day("a",20240301,20240301))).size());
    }
    @Test public void yearsOfDailyImportsProduceOnePredicate(){
        List<CloudPolicy.Range> days=new ArrayList<>();LocalDate d=LocalDate.of(2024,1,1);
        for(int i=0;i<1500;i++){var v=d.plusDays(i);int n=v.getYear()*10000+v.getMonthValue()*100+v.getDayOfMonth();days.add(day("a",n,n));}
        CloudPolicy.replace(days);assertEquals(1,CloudPolicy.snapshot().size());
        assertEquals(1,CloudPolicy.adaptSql("SELECT * FROM DBSportDataStat WHERE sync_status=0").split(" BETWEEN ",-1).length-1);
    }
    @Test public void timeIntervalsDoNotCoverUnrelatedMilliseconds(){
        var result=CloudPolicy.compact(List.of(raw(100,200),raw(201,250),raw(190,240),raw(252,300)));
        assertEquals(2,result.size());assertEquals(100,result.get(0).from());assertEquals(250,result.get(0).until());
    }
    private CloudPolicy.Range raw(long a,long b){return new CloudPolicy.Range("a","DBHeartRate",a,b,20261201,20261201);}
    @Test public void sparseHistoryUsesBalancedExpressionTree(){
        List<CloudPolicy.Range> rows=new ArrayList<>();for(int i=0;i<4000;i++)rows.add(raw(i*3L,i*3L));CloudPolicy.replace(rows);
        String sql=CloudPolicy.adaptSql("SELECT * FROM DBHeartRate WHERE sync_status=0");int depth=0,max=0;
        for(char c:sql.toCharArray()){if(c=='(')max=Math.max(max,++depth);if(c==')')depth--;}
        assertEquals(0,depth);assertTrue(max<25);assertEquals(4000,CloudPolicy.snapshot().size());
    }
    @Test public void disabledStartupDoesNotPollOrForgetHistory(){
        assertEquals(-1,CloudPolicyStartup.retryDelay(1,false));assertEquals(-1,CloudPolicyStartup.retryDelay(5,true));
        assertFalse(CloudPolicyStartup.canLoad(false,false));assertTrue(CloudPolicyStartup.canLoad(true,false));assertTrue(CloudPolicyStartup.canLoad(false,true));
        CloudPolicy.reset();String sql="SELECT * FROM DBSportDataStat WHERE sync_status=0";assertTrue(CloudPolicy.adaptSql(sql).contains("NOT (1)"));
        CloudPolicy.replace(List.of(day("old",20261231,20261231)));assertTrue(CloudPolicy.adaptSql(sql).contains("ssoid='old'"));
        CloudPolicy.replace(List.of());assertEquals(sql,CloudPolicy.adaptSql(sql));
    }
}
