package io.github.watchlink.mydevices;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ControlCenterPolicyTest {
    private final String watch = MyDevicesCardCodec.DEVICE_ID_PREFIX + "test";
    @Test public void pinPreservesOtherOrderAndNeverMutatesSavedList() {
        List<String> saved = List.of("headphones", watch, "car");
        assertEquals(List.of(watch,"headphones","car"), ControlCenterPolicy.pin(saved,watch));
        assertEquals(List.of("headphones",watch,"car"),saved);
        assertEquals(List.of(watch,"car"),ControlCenterPolicy.pin(List.of("car"),watch));
    }
    @Test public void unknownSchemaAndForeignIdentityPassThrough() {
        List<?> unknown=List.of(1,2);
        assertSame(unknown,ControlCenterPolicy.pin(unknown,watch));
        List<String> saved=List.of("headphones");
        assertSame(saved,ControlCenterPolicy.pin(saved,"foreign"));
    }
}
