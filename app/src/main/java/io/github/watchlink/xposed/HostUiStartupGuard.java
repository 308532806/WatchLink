package io.github.watchlink.xposed;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.widget.Toast;
import androidx.annotation.RequiresApi;
import io.github.watchlink.BuildConfig;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.diagnostics.DiagnosticJournal;
import io.github.watchlink.diagnostics.StartupWindow;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** Open on an install worker. Stores no health data; never installs process-wide exit hooks. */
@RequiresApi(34)
final class HostUiStartupGuard implements AutoCloseable {
    private final SharedPreferences prefs;
    private final String run = UUID.randomUUID().toString();
    private final String group;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "WatchLink-ui-survival"); t.setDaemon(true); return t;
    });
    private boolean allowed, closed, completed;
    private final Runnable survived = () -> {
        synchronized (this) {
            if (!closed) io.execute(this::clean);
        }
    };

    private HostUiStartupGuard(Context app, SharedPreferences remote, String group) {
        this.group = group;
        prefs = app.getSharedPreferences(BuildConfig.APPLICATION_ID + ".ui_guard_" + group, Context.MODE_PRIVATE);
        DiagnosticJournal.install(app);
        try {
            var info = app.getApplicationInfo();
            ArrayList<String> sources = new ArrayList<>(); sources.add(info.sourceDir);
            if (info.splitSourceDirs != null) sources.addAll(java.util.List.of(info.splitSourceDirs));
            String reset = remote == null ? "" : remote.getString(WatchLinkPrefs.KEY_UI_RECOVERY_TOKEN, "");
            String identity = ApkSymbolCache.fingerprint("ui-v1:" + BuildConfig.VERSION_CODE + ":" + reset,
                    sources.toArray(String[]::new));
            boolean same = identity.equals(prefs.getString("identity", ""));
            int failures = same ? prefs.getInt("failures", 0) : 0;
            if (failures >= StartupWindow.LIMIT) {
                ProbeLog.info("UI_STARTUP_BLOCKED group=" + group);
                main.post(() -> Toast.makeText(app, "WatchLink 已暂停异常的界面增强，可在状态与诊断中重试", Toast.LENGTH_LONG).show());
                return;
            }
            long death = 0; boolean crash = false;
            int oldPid = prefs.getInt("pid", -1);
            if (same && prefs.getBoolean("pending", false) && oldPid > 0 && oldPid != Process.myPid()) {
                ActivityManager manager = app.getSystemService(ActivityManager.class);
                if (manager != null) for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(null, oldPid, 8)) {
                    if (!Application.getProcessName().equals(exit.getProcessName())) continue;
                    if (exit.getTimestamp() < prefs.getLong("start", 0)) continue;
                    death = exit.getTimestamp();
                    crash = exit.getReason() == ApplicationExitInfo.REASON_CRASH
                            || exit.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE
                            || exit.getReason() == ApplicationExitInfo.REASON_ANR;
                    break;
                }
            }
            failures = StartupWindow.failures(failures, same, prefs.getBoolean("pending", false),
                    prefs.getLong("start", 0), prefs.getLong("end", 0), death, crash);
            long now = System.currentTimeMillis();
            // Include installation itself, then tighten to six seconds once hooks are installed.
            allowed = failures < StartupWindow.LIMIT;
            boolean saved = prefs.edit().clear().putString("identity", identity).putString("run", run)
                    .putInt("failures", failures).putInt("pid", Process.myPid())
                    .putLong("start", now).putLong("end", now + 60_000L).putBoolean("pending", allowed).commit();
            allowed &= saved;
            ProbeLog.info((allowed ? "UI_STARTUP_ARMED" : "UI_STARTUP_BLOCKED") + " group=" + group);
            if (!allowed) main.post(() -> Toast.makeText(app,
                    "WatchLink 已暂停异常的界面增强，可在状态与诊断中重试", Toast.LENGTH_LONG).show());
        } catch (RuntimeException unavailable) {
            allowed = false;
            ProbeLog.failure("UI_STARTUP_UNAVAILABLE group=" + group, unavailable);
        }
    }

    static HostUiStartupGuard open(Context app, SharedPreferences remote, String group) {
        return new HostUiStartupGuard(app, remote, group);
    }

    boolean allowed() { return allowed; }

    /** Called by the install worker. Success requires a responsive main loop after the window. */
    synchronized void installed() {
        if (!allowed || closed) return;
        prefs.edit().putLong("end", System.currentTimeMillis() + StartupWindow.WINDOW_MS).commit();
        main.postDelayed(survived, StartupWindow.WINDOW_MS);
    }

    private synchronized void clean() {
        if (completed) return;
        if (run.equals(prefs.getString("run", ""))) {
            prefs.edit().putBoolean("pending", false).putInt("failures", 0).commit();
            ProbeLog.info("UI_STARTUP_SURVIVED group=" + group);
        }
        completed = true;
        io.shutdown();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true; main.removeCallbacks(survived);
        // Intentional teardown/hot reload must never count as a failed boot.
        if (allowed && !completed) io.execute(this::clean);
        else io.shutdown();
    }
}
