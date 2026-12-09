package io.github.watchlink.xposed;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CalendarActionTargetTest {
    static class Bean {}
    interface Listener {}
    record Card(CalendarActionTarget.Occurrence key) {}
    static class Window {
        Bean bean;
        Listener listener;
    }
    static class Lock {
        static Bean bean;
        static Listener listener;
    }
    @Test public void selectsOnlyOneCardOfTheSameKindAndOccurrence() throws Exception {
        var key = new CalendarActionTarget.Occurrence(Bean.class, 7, 123);
        var target = new CalendarActionTarget(new Bean(), null, key);
        Card a = new Card(key);
        Card later = new Card(new CalendarActionTarget.Occurrence(Bean.class, 7, 456));
        Card otherType = new Card(new CalendarActionTarget.Occurrence(Window.class, 7, 123));
        CalendarActionTarget.CardOccurrence identify = c -> ((Card)c).key();
        assertSame(a, target.matchingCard(List.of(later, a, otherType), identify));
        assertNull(target.matchingCard(List.of(later, otherType), identify));
        assertNull(target.matchingCard(List.of(a, new Card(key)), identify));
        assertNull(target.matchingCard(List.of(a, new Card(null)), identify));
    }
    @Test public void requiresBothNativeObjectsAtExecutionTime() throws Exception {
        var window = new Window();
        window.bean = new Bean();
        window.listener = new Listener() {};
        var target = new CalendarActionTarget(window.bean, window.listener, null);
        assertTrue(target.ownsUi(window, Listener.class, Bean.class, false));
        Lock.bean = window.bean;
        Lock.listener = window.listener;
        assertTrue(target.ownsUi(new Lock(), Listener.class, Bean.class, true));
        window.listener = new Listener() {};
        assertFalse(target.ownsUi(window, Listener.class, Bean.class, false));
        Lock.bean = new Bean();
        assertFalse(target.ownsUi(new Lock(), Listener.class, Bean.class, true));
    }
}
