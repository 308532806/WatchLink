package io.github.watchlink.alarm.probe;

import android.util.Log;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import io.github.watchlink.diagnostics.RepeatedEvents;
import android.os.SystemClock;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Never pass exception messages, alarm data, callback objects, URIs or payloads here. */
public final class ProbeLog {
    private static final RepeatedEvents repeated = new RepeatedEvents();
    private static final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, r -> {
        Thread thread = new Thread(r, "WatchLink-log-summary"); thread.setDaemon(true); return thread;
    });
    static {
        timer.setKeepAliveTime(15, TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
        timer.setRemoveOnCancelPolicy(true);
    }
    private static ScheduledFuture<?> pending;
    private ProbeLog() { }
    public static void info(String message) {
        log(Log.INFO, message);
    }
    public static void failure(String operation, Throwable error) {
        String message = operation + " type=" + error.getClass().getSimpleName();
        log(Log.WARN, message);
    }

    private static synchronized void log(int priority, String message) {
        if (message == null) return;
        if (message.length() > 512) { emit(priority + " " + message); return; }
        long now = SystemClock.elapsedRealtime();
        for (String event : repeated.accept(priority + " " + message, now)) emit(event);
        schedule(now);
    }

    private static void emit(String event) {
        String text = event.substring(2);
        Log.println(event.charAt(0) - '0', "WatchLink", text);
        DiagnosticJournal.record(text);
    }

    private static void schedule(long now) {
        if (pending != null) return;
        long delay = repeated.nextDelay(now);
        if (delay == Long.MAX_VALUE) return;
        pending = timer.schedule(() -> {
            synchronized (ProbeLog.class) {
                pending = null;
                long at = SystemClock.elapsedRealtime();
                for (String event : repeated.drain(at, false)) emit(event);
                schedule(at);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    /** Flush before diagnostics export and intentional module teardown; no tail is lost. */
    public static synchronized void flushRepeated() {
        if (pending != null) { pending.cancel(false); pending = null; }
        for (String event : repeated.drain(SystemClock.elapsedRealtime(), true)) emit(event);
    }
}
