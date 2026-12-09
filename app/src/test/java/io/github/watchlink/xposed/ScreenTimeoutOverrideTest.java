package io.github.watchlink.xposed;

import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenTimeoutOverrideTest {
    private static class Store implements ScreenTimeoutOverride.Settings {
        Integer journal;
        int timeout = 3_000;
        boolean writable = true, durable = true;
        public Integer pending() { return journal; }
        public boolean save(int value) { if (durable) journal = value; return durable; }
        public boolean clear() { journal = null; return true; }
        public int read() { return timeout; }
        public boolean write(int value) { if (writable) timeout = value; return writable; }
    }

    @Test public void restoreRetainsJournalUntilPermissionReturns() throws Exception {
        Store s = new Store();
        assertTrue(ScreenTimeoutOverride.begin(s));
        s.writable = false;
        assertFalse(ScreenTimeoutOverride.restore(s));
        assertEquals(Integer.valueOf(3_000), s.journal);
        s.writable = true;
        assertTrue(ScreenTimeoutOverride.restore(s));
        assertEquals(3_000, s.timeout);
        assertNull(s.journal);
    }

    @Test public void respectsUserChangeAndRequiresDurableBackup() throws Exception {
        Store s = new Store();
        s.durable = false;
        assertFalse(ScreenTimeoutOverride.begin(s));
        assertEquals(3_000, s.timeout);
        s.durable = true;
        assertTrue(ScreenTimeoutOverride.begin(s));
        s.timeout = 22_000;
        assertTrue(ScreenTimeoutOverride.restore(s));
        assertEquals(22_000, s.timeout);
        assertNull(s.journal);
    }
}
