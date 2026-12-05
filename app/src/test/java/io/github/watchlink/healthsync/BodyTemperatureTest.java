package io.github.watchlink.healthsync;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class BodyTemperatureTest {
    @Test public void preservesHuaweiResultAndKeepsItSeparateFromSkinAndBaseline()throws Exception {
        assertEquals(3675,BodyTemperatureStore.centiCelsius(36.745));
        long from=1796371200000L;
        var core=new SyncRecord(SyncRecord.BODY_TEMPERATURE,from,from+1,3675,0,0,0,"Asia/Shanghai");
        var skin=new SyncRecord(SyncRecord.WRIST,from,from+1,3370,0,0,0,"Asia/Shanghai");
        var batch=new SyncBatch("a".repeat(64),from,from+1000,List.of(core,skin));
        var decoded=SyncBatch.decode(batch.encode());
        assertEquals(batch,decoded);
        assertNotEquals(decoded.records().get(0).kind(),decoded.records().get(1).kind());
        assertThrows(IllegalArgumentException.class,()->new SyncRecord(SyncRecord.BODY_TEMPERATURE,from,from+1,3675,3370,0,0,"UTC"));
    }
    @Test public void rejectsInvalidNumericValuesRatherThanInventingAResult() {
        for(double value:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,0,100})
            assertThrows(IllegalArgumentException.class,()->BodyTemperatureStore.centiCelsius(value));
    }
}
