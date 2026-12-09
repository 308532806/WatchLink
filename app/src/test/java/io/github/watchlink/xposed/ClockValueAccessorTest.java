package io.github.watchlink.xposed;

import org.junit.Test;
import static org.junit.Assert.*;

public class ClockValueAccessorTest {
    public static class Occurrence {
        public long id = 41;
        private long other = 99;
        public long getId() { return id; }
        public static Occurrence application = new Occurrence();
        public static Occurrence getApplication() { return application; }
    }

    public static class Child extends Occurrence {}

    @Test public void getterAndInlinedFieldReadTheSameLiveInstance() throws Exception {
        Occurrence ring = new Occurrence();
        var old = ClockValueAccessor.bind(Occurrence.class, "getId", long.class, false);
        var inlined = ClockValueAccessor.bind(Occurrence.class, "field:id", long.class, false);
        ring.id = 75;
        assertEquals(75L, old.read(ring));
        assertEquals(old.read(ring), inlined.read(ring));
        assertSame(Occurrence.application, ClockValueAccessor.bind(Occurrence.class,
                "getApplication", Occurrence.class, true).read(null));
        assertSame(Occurrence.application, ClockValueAccessor.bind(Occurrence.class,
                "field:application", Occurrence.class, true).read(null));
    }

    @Test public void refusesWrongTypeVisibilityOwnerOrStaticMode() {
        assertThrows(NoSuchFieldException.class,
                () -> ClockValueAccessor.bind(Occurrence.class, "field:id", int.class, false));
        assertThrows(NoSuchFieldException.class,
                () -> ClockValueAccessor.bind(Occurrence.class, "field:other", long.class, false));
        assertThrows(NoSuchFieldException.class,
                () -> ClockValueAccessor.bind(Child.class, "field:id", long.class, false));
        assertThrows(NoSuchFieldException.class,
                () -> ClockValueAccessor.bind(Occurrence.class, "field:application", Occurrence.class, false));
        assertThrows(NoSuchMethodException.class,
                () -> ClockValueAccessor.bind(Occurrence.class, "getId", long.class, true));
    }
}
