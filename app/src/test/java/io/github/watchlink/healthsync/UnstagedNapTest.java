package io.github.watchlink.healthsync;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
public class UnstagedNapTest {
    @Test public void invalidOrOverlappingIntervalsCannotInventExtraSleep() {
        var a=new UnstagedNap(1000000,2200000,20);
        var overlap=new UnstagedNap(1600000,2800000,20);
        var adjacent=new UnstagedNap(2200000,2800000,10);
        assertEquals(List.of(a,adjacent),UnstagedNap.distinct(List.of(adjacent,a,a,overlap,new UnstagedNap(1,60001,80))));
    }
    @Test public void midnightAndPartialMinutesRemainValidWithoutStages() {
        var nap=new UnstagedNap(86340000,87001000,11);
        assertTrue(nap.valid());assertFalse(nap.overlaps(87001000,88000000));
        assertTrue(nap.overlaps(86000000,86400000));
        assertFalse(new UnstagedNap(1000,1000,1).valid());
    }
}
