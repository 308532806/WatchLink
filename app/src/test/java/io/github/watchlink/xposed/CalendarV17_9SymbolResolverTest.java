package io.github.watchlink.xposed;

import java.io.File;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Optional regression test against a pulled ColorOS Calendar 17.9.x APK (or reduced DEX zip). */
public class CalendarV17_9SymbolResolverTest {
    @Test public void resolvesCalendar17_9FromServiceStartCommand() {
        String path = System.getenv("WATCHLINK_CALENDAR_V2_APK");
        File apk = path == null ? null : new File(path);
        assumeTrue("Calendar 17.9 fixture missing", apk != null && apk.isFile());

        CalendarSymbolResolver.Symbols symbols = CalendarSymbolResolver.scanApk(apk.getAbsolutePath());
        assertNotNull(symbols);
        assertEquals("DEX_SCAN", symbols.source());
        assertNotNull(symbols.service());
        assertTrue(symbols.actionContractVerified());
        assertEquals("onStartCommand", symbols.showUiMethod());
        assertEquals("getTitle", symbols.titleGetter());
        assertEquals("getTargetId", symbols.targetIdGetter());
        assertFalse(symbols.service().records().isEmpty());
        assertFalse(symbols.service().recordInfo().isEmpty());
        assertFalse(symbols.service().recordClass().isEmpty());
        assertFalse(symbols.service().showing().isEmpty());
        assertFalse(symbols.listenerDismissMethod().isEmpty());
        assertFalse(symbols.listenerSnoozeMethod().isEmpty());
        assertFalse(symbols.lockScreenDismissMethod().isEmpty());
        assertFalse(symbols.lockScreenSnoozeMethod().isEmpty());
        assertFalse(symbols.topWindowClass().isEmpty());
        assertFalse(symbols.topWindowDismissMethod().isEmpty());
        assertFalse(symbols.topWindowSnoozeMethod().isEmpty());
        assertTrue(symbols.stopRingNoArgMethod().isEmpty());
        assertTrue(symbols.applicationGetter().isEmpty());
        assertTrue(symbols.fluidCheckInterface().isEmpty());
    }
}
