package io.github.watchlink.healthsync;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class EcgRecordTest {
    private static final long T=1796371200000L;
    private List<Float> samples(){List<Float> r=new ArrayList<>();for(int i=0;i<EcgRecord.SAMPLES;i++)r.add((i%100-50)/100f);return r;}
    @Test public void fullSequencePreservesTimingAndDoesNotMutateCaller() {
        var source=samples();var row=new EcgRecord(T,T+30000,60,source,"1.0.0",0);source.set(0,99f);
        assertEquals(-.5f,row.samples().get(0),0);assertEquals(0,row.seconds(0),0);assertEquals(29.998,row.seconds(14999),.00001);
        assertThrows(UnsupportedOperationException.class,()->row.samples().set(0,1f));
    }
    @Test public void calibratedAmplitudeConversionPreservesSignAndZero() {
        var values=samples();values.set(0,1_000_000f);values.set(1,-250_000f);values.set(2,0f);
        var row=new EcgRecord(T,T+30000,60,values,"1",0);
        assertEquals(1f,row.millivolts(0),0);assertEquals(-.25f,row.millivolts(1),0);assertEquals(0f,row.millivolts(2),0);
        assertEquals(1_000_000f,row.samples().get(0),0);
    }
    @Test public void thumbnailWrongDurationUnknownResultAndNonfiniteAreRejected() {
        assertThrows(IllegalArgumentException.class,()->new EcgRecord(T,T+30000,60,List.of(1f),"1",0));
        assertThrows(IllegalArgumentException.class,()->new EcgRecord(T,T+60000,60,samples(),"1",0));
        assertThrows(IllegalArgumentException.class,()->new EcgRecord(T,T+30000,60,samples(),"1",3));
        var values=samples();values.set(12,Float.NaN);assertThrows(IllegalArgumentException.class,()->new EcgRecord(T,T+30000,60,values,"1",0));
    }
    @Test public void wireRoundTripKeepsEveryFloatAndPrivateFieldsStayOutOfLogs()throws Exception {
        var row=new EcgRecord(T,T+30000,60,samples(),"1.0.0",0);
        var batch=new SyncBatch("a".repeat(64),T,T+60000,List.of(),List.of(),List.of(),List.of(row));
        assertEquals(batch,SyncBatch.decode(batch.encode()));assertEquals("EcgRecord(samples=15000)",row.toString());
        assertThrows(IllegalArgumentException.class,()->new SyncBatch("a".repeat(64),T,T+60000,List.of(),List.of(),List.of(),Collections.nCopies(33,row)));
    }
}
