package io.github.watchlink.healthsync;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class EcgPreviewTest {
    @Test public void stableWindowMatchesPhoneAndWideChart(){
        var source=Collections.nCopies(15000,100_000f);
        var phone=EcgPreview.prepare(source,500,400);assertEquals(1251,phone.points().size());assertEquals(1,phone.points().get(0).seconds(),0);assertEquals(3.5,phone.points().get(1250).seconds(),0);
        var wide=EcgPreview.prepare(source,500,700);assertEquals(2501,wide.points().size());assertEquals(6,wide.until(),0);
    }
    @Test public void removesMedianOnlyInDisplayAndKeepsPhysiologicalPeaks(){
        var samples=new ArrayList<>(Collections.nCopies(3001,400_000f));for(int i=1000;i<1100;i++)samples.set(i,1_600_000f);
        var result=EcgPreview.prepare(samples,500,400);assertEquals(0,result.points().get(0).millivolts(),.0001);assertEquals(1.2,result.points().get(500).millivolts(),.0001);assertEquals(1.5,result.limit(),.0001);assertEquals(1_600_000f,samples.get(1000),0);
    }
    @Test public void emptyShortFlatAndOutlierLimitsAreSafe(){
        assertTrue(EcgPreview.prepare(List.of(),500,400).points().isEmpty());assertTrue(EcgPreview.prepare(Collections.nCopies(499,0f),500,400).points().isEmpty());
        assertEquals(1,EcgPreview.prepare(Collections.nCopies(501,0f),500,400).points().size());assertEquals(.75,EcgPreview.prepare(Collections.nCopies(600,0f),500,400).limit(),0);
        var samples=new ArrayList<>(Collections.nCopies(1751,0f));for(int i=600;i<700;i++)samples.set(i,10_000_000f);assertEquals(2,EcgPreview.prepare(samples,500,400).limit(),0);
        samples.set(501,Float.NaN);assertThrows(IllegalArgumentException.class,()->EcgPreview.prepare(samples,500,400));
    }
}
