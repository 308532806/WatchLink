package io.github.watchlink.xposed;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handles watch-face trial auto-save and designer-channel local install in Huawei Health main process.
 * Lazy-installs hooks only when at least one watch-face switch is enabled, performs all disk I/O off
 * the main thread, uses monotonic session IDs to avoid races, and holds no background polling timers.
 */
final class WatchFaceTrialBridge implements AutoCloseable {
    private static final long FRESH_CAPTURE_WINDOW_MS = 60_000L;
    private static final long SAME_TRIAL_DEDUP_MS = 25_000L;
    private static final long TRIGGER_DELAY_MS = 3_000L;
    private static final long FAST_INSTALL_DELAY_MS = 350L;
    private static final long FAST_H5_SETTLE_DELAY_MS = 6_000L;
    private static final long FALLBACK_TIMEOUT_MS = 45_000L;
    private static final long WAIT_CAPTURE_TIMEOUT_MS = 15_000L;

    private final HealthPurificationBridge host;
    private final Application application;
    private final SharedPreferences remote;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener;
    private final String[] sources;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ThreadLocal<Boolean> normalOperateBypass = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final AtomicBoolean hooksInstalled = new AtomicBoolean();
    private final AtomicBoolean hooksInstalling = new AtomicBoolean();
    private final AtomicInteger installSession = new AtomicInteger();
    private final AtomicInteger pendingTrialSession = new AtomicInteger();
    private final AtomicInteger waitingCaptureSession = new AtomicInteger();
    private final AtomicBoolean designerInstallInFlight = new AtomicBoolean();
    private final AtomicBoolean lastCaptureConsumed = new AtomicBoolean(true);

    private volatile boolean closed;
    private volatile boolean forceTrialEnabled;
    private volatile boolean dumpEnabled;
    private volatile boolean autoInstallEnabled = true;
    private volatile boolean fastInstallEnabled;
    private volatile boolean notifyEnabled = true;
    private volatile String dumpDirUri = "";

    private volatile WatchFaceSymbolResolver.Symbols resolvedSymbols;
    private volatile long sessionArmedAt;
    private volatile long lastCaptureAt;
    private volatile File lastCachedFile;
    private volatile String lastFaceName = "";
    private volatile String lastDisplayTitle = "";
    private volatile WeakReference<Activity> webActivityRef = new WeakReference<>(null);
    private volatile WeakReference<Object> fastInterceptCallbackRef = new WeakReference<>(null);
    private Runnable pendingFallbackTask;
    private Runnable pendingTriggerTask;
    private Runnable pendingWaitTimeoutTask;
    private Runnable pendingFastSettleTask;

    WatchFaceTrialBridge(HealthPurificationBridge host, Application app, SharedPreferences remote) {
        this.host = host;
        this.application = app;
        this.remote = remote;
        this.sources = extractSources(app.getApplicationInfo());
        this.listener = (prefs, key) -> {
            if (closed) return;
            if (key == null || WatchLinkPrefs.watchFaceKey(key)) {
                refresh();
                if (needsHooks()) ensureHooksInstalledAsync();
            }
        };
        refresh();
    }

    void install() {
        synchronized (this) {
            if (closed) return;
            if (remote != null) {
                try {
                    remote.registerOnSharedPreferenceChangeListener(listener);
                } catch (RuntimeException error) {
                    host.failure("WATCHFACE_PREFS_LISTENER", error);
                }
            }
        }
        refresh();
        if (closed || !needsHooks()) return;
        installHooksNow();
    }

    private boolean needsHooks() {
        return !closed && (dumpEnabled || forceTrialEnabled);
    }

    private void ensureHooksInstalledAsync() {
        if (closed || hooksInstalled.get() || !hooksInstalling.compareAndSet(false, true)) return;
        host.execute(() -> {
            try {
                installHooksNow();
            } finally {
                hooksInstalling.set(false);
            }
        });
    }

    private void installHooksNow() {
        if (closed || hooksInstalled.get()) return;
        try {
            ApkSymbolCache cache = new ApkSymbolCache(application, "watchface");
            WatchFaceSymbolResolver.Symbols symbols =
                    WatchFaceSymbolResolver.resolve(host.loader, cache, sources);
            if (symbols == null) {
                host.failure("WATCHFACE_SYMBOLS", new NoSuchMethodException("WatchFace symbols unavailable"));
                return;
            }
            resolvedSymbols = symbols;
            ProbeLog.info("HEALTH_PURIFY_WATCHFACE_SYMBOLS source=" + symbols.source());
            if (closed) return;
            host.attempt("WATCHFACE_NORMAL_INSTALL", () -> installNormalInstall(symbols));
            host.attempt("WATCHFACE_FORCE_TRIAL_START", () -> installForceTrial(symbols));
            host.attempt("WATCHFACE_FORCE_TRIAL_SUPPORT", () -> installForceSupport(symbols));
            host.attempt("WATCHFACE_DUMP", () -> installDump(symbols));
            host.attempt("WATCHFACE_WEB_ACTIVITY", this::installWebActivityHook);
            host.attempt("WATCHFACE_INSTALL_RESULT", () -> installInstallResultHook(symbols));
            host.attempt("WATCHFACE_DESIGNER_DIALOG", this::installDesignerDialogHook);
            hooksInstalled.set(true);
        } catch (RuntimeException | LinkageError error) {
            host.failure("WATCHFACE_RESOLVE", error);
        }
    }

    private void installForceTrial(WatchFaceSymbolResolver.Symbols symbols) throws ReflectiveOperationException {
        if (empty(symbols.tryOutClass()) || empty(symbols.startMethod()) || empty(symbols.paidMethod())) {
            return;
        }
        Class<?> beanType = host.type("com.huawei.watchface.mvp.model.datatype.TryoutBean");
        Method start = host.method(symbols.tryOutClass(), symbols.startMethod(), void.class, beanType);
        Method paid = host.method(symbols.tryOutClass(), symbols.paidMethod(), void.class,
                String.class, String.class);
        Method getId = host.method("com.huawei.watchface.mvp.model.datatype.TryoutBean",
                "getTryOutHiTopId", String.class);
        Method getVersion = host.method("com.huawei.watchface.mvp.model.datatype.TryoutBean",
                "getVersion", String.class);
        host.add(start, "watchface.force_trial.start", chain -> {
            if (closed || !forceTrialEnabled) return chain.proceed();
            Object bean = chain.getArg(0);
            try {
                Object id = getId.invoke(bean);
                Object version = getVersion.invoke(bean);
                if (!(id instanceof String) || !(version instanceof String)) return chain.proceed();
                paid.invoke(chain.getThisObject(), id, version);
                host.hit("watchface_force_trial");
                return null;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                host.failure("WATCHFACE_FORCE_TRIAL_CALL", error);
                return chain.proceed();
            }
        }, true);
    }

    private void installForceSupport(WatchFaceSymbolResolver.Symbols symbols) throws ReflectiveOperationException {
        if (empty(symbols.tryOutClass()) || empty(symbols.supportMethod())
                || empty(symbols.btManagerClass()) || empty(symbols.btSupportMethod())) {
            return;
        }
        Method systemSupport = host.method(symbols.tryOutClass(), symbols.supportMethod(), boolean.class);
        Method btSupport = host.method(symbols.btManagerClass(), symbols.btSupportMethod(), boolean.class);
        host.add(systemSupport, "watchface.force_trial.system_support", chain -> {
            if (closed || !forceTrialEnabled) return chain.proceed();
            host.hit("watchface_trial_system_support");
            return Boolean.TRUE;
        }, true);
        host.add(btSupport, "watchface.force_trial.bt_support", chain -> {
            if (closed || !forceTrialEnabled) return chain.proceed();
            host.hit("watchface_trial_bt_support");
            return Boolean.TRUE;
        }, true);
    }

    private void installNormalInstall(WatchFaceSymbolResolver.Symbols symbols)
            throws ReflectiveOperationException {
        if (empty(symbols.btManagerClass()) || empty(symbols.btOperateMethod())) {
            throw new NoSuchMethodException("Watchface operateDevice symbols unavailable");
        }
        Class<?> info = host.type("com.huawei.watchface.mvp.model.datatype.WatchResourcesInfo");
        Class<?> callback = host.type("com.huawei.watchface.utils.callback.IBaseResponseCallback");
        Method operate = host.method(symbols.btManagerClass(), symbols.btOperateMethod(), void.class,
                info, int.class, callback, boolean.class, boolean.class);

        if (!empty(symbols.signatureClass()) && !empty(symbols.signatureMethod())) {
            Method requestSignature = host.method(symbols.signatureClass(), symbols.signatureMethod(),
                    boolean.class, String.class, String.class, int.class, boolean.class);
            host.add(requestSignature, "watchface.normal_signature", chain -> {
                if (closed || !forceTrialEnabled) return chain.proceed();
                Object opArg = chain.getArg(2);
                if (!(opArg instanceof Integer op) || op != 1) return chain.proceed();
                Object id = chain.getArg(0);
                Object version = chain.getArg(1);
                if (!(id instanceof String) || !(version instanceof String)) return chain.proceed();
                boolean vip = Boolean.TRUE.equals(chain.getArg(3));
                try {
                    Object result = requestSignature.invoke(chain.getThisObject(), id, version, 0, vip);
                    host.hit("watchface_normal_signature");
                    return result;
                } catch (java.lang.reflect.InvocationTargetException wrapped) {
                    Throwable cause = wrapped.getCause();
                    if (cause instanceof RuntimeException runtime) throw runtime;
                    if (cause instanceof Error error) throw error;
                    host.failure("WATCHFACE_NORMAL_SIGNATURE", cause);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    host.failure("WATCHFACE_NORMAL_SIGNATURE", error);
                }
                return chain.proceed();
            }, true);
        }

        host.add(operate, "watchface.normal_apply", chain -> {
            Object opArgPre = chain.getArg(1);
            boolean trialStart = opArgPre instanceof Integer && ((Integer) opArgPre) == 5;
            if (trialStart && !closed && dumpEnabled && autoInstallEnabled) {
                boolean intercepted = armOrFastInstall(chain.getArg(2));
                if (intercepted) return null;
            }
            if (closed || !forceTrialEnabled || normalOperateBypass.get()) return chain.proceed();
            Object opArg = chain.getArg(1);
            if (!(opArg instanceof Integer op) || op != 5) return chain.proceed();
            normalOperateBypass.set(Boolean.TRUE);
            try {
                Object result = operate.invoke(chain.getThisObject(), chain.getArg(0), 1,
                        chain.getArg(2), chain.getArg(3), chain.getArg(4));
                host.hit("watchface_normal_apply");
                return result;
            } catch (java.lang.reflect.InvocationTargetException wrapped) {
                Throwable cause = wrapped.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                host.failure("WATCHFACE_NORMAL_APPLY", cause);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                host.failure("WATCHFACE_NORMAL_APPLY", error);
            } finally {
                normalOperateBypass.remove();
            }
            return chain.proceed();
        }, true);
    }

    private void installDump(WatchFaceSymbolResolver.Symbols symbols) throws ReflectiveOperationException {
        if (empty(symbols.filePullerClass()) || empty(symbols.deleteFileMethod())
                || empty(symbols.decryptClass()) || empty(symbols.decryptMethod())) {
            throw new NoSuchMethodException("Watchface dump symbols unavailable");
        }
        Method delete = host.method(symbols.filePullerClass(), symbols.deleteFileMethod(),
                void.class, String.class);
        Method decrypt = host.method(symbols.decryptClass(), symbols.decryptMethod(),
                byte[].class, File.class);
        if (!Modifier.isStatic(decrypt.getModifiers())) {
            throw new NoSuchMethodException("Watchface decrypt method is not static");
        }
        host.add(delete, "watchface.dump.delete", chain -> {
            if (!closed && dumpEnabled) {
                Object arg = chain.getArg(0);
                if (arg instanceof String path) {
                    try {
                        captureWatchFace(path, decrypt);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError | IOException error) {
                        host.failure("WATCHFACE_DUMP", error);
                    }
                }
            }
            return chain.proceed();
        }, true);
    }

    private void captureWatchFace(String path, Method decrypt)
            throws ReflectiveOperationException, IOException {
        if (path == null || path.isEmpty()) return;
        File source = new File(path);
        if (!source.isFile() || source.length() <= 0) return;
        String name = source.getName();
        if (name.isEmpty()) return;
        byte[] bytes = (byte[]) decrypt.invoke(null, source);
        if (bytes == null || bytes.length == 0) {
            host.event("WATCHFACE_DUMP_EMPTY");
            return;
        }
        WatchFaceFileCatalog.HwtMetadata meta = WatchFaceFileCatalog.parseHwtMetadata(bytes);
        String outputName = WatchFaceFileCatalog.buildOutputFileName(meta.title(), name);
        String displayTitle = !meta.title().isEmpty() ? meta.title() : outputName;
        ProbeLog.info("WATCHFACE_CAPTURED name=" + outputName + " bytes=" + bytes.length);

        if (dumpEnabled) {
            boolean dumped = writeDump(bytes, outputName);
            if (dumped) {
                showToast("已保存表盘：" + displayTitle);
            }
        }
        File cachedFile = writeInstallCache(bytes, outputName);
        lastFaceName = outputName;
        lastDisplayTitle = displayTitle;
        lastCachedFile = cachedFile;
        lastCaptureAt = SystemClock.elapsedRealtime();
        lastCaptureConsumed.set(false);

        int waiting = waitingCaptureSession.getAndSet(0);
        if (waiting > 0 && cachedFile != null) {
            cancelPendingWaitTimeout();
            mainHandler.post(() -> runDesignerInstall(waiting));
        }
    }

    private boolean writeDump(byte[] bytes, String outputName) {
        File directory = WatchFaceFileCatalog.resolveTreeDirectory(dumpDirUri);
        if (directory == null) {
            try {
                File base = application.getExternalFilesDir(null);
                if (base != null) directory = new File(base, "WatchLink");
            } catch (RuntimeException ignored) {
            }
        }
        if (directory == null) {
            host.event("WATCHFACE_DUMP_UNSUPPORTED_DIR");
            return false;
        }
        if (!directory.exists() && !directory.mkdirs() && !directory.exists()) {
            host.event("WATCHFACE_DUMP_MKDIR_FAILED");
            return false;
        }
        try {
            File temp = new File(directory, outputName + ".part");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
            }
            File target = new File(directory, outputName);
            if (target.exists() && !target.delete()) {
                temp.delete();
                host.event("WATCHFACE_DUMP_REPLACE_FAILED");
                return false;
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                host.event("WATCHFACE_DUMP_RENAME_FAILED");
                return false;
            }
            host.event("WATCHFACE_DUMP_OK file=" + outputName);
            return true;
        } catch (IOException error) {
            host.failure("WATCHFACE_DUMP", error);
            return false;
        }
    }

    private File writeInstallCache(byte[] bytes, String outputName) {
        try {
            File dir = new File(application.getCacheDir(), "watchlink");
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_DIR");
                return null;
            }
            File[] existing = dir.listFiles();
            if (existing != null) {
                for (File old : existing) {
                    if (old != null && old.isFile() && !old.getName().equals(outputName)) {
                        old.delete();
                    }
                }
            }
            File temp = new File(dir, outputName + ".part");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
            }
            File target = new File(dir, outputName);
            if (target.exists() && !target.delete()) {
                temp.delete();
                return null;
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                return null;
            }
            return target;
        } catch (IOException | RuntimeException error) {
            ProbeLog.info("WATCHFACE_CACHE_WRITE_FAILED " + errorSummary(error));
            return null;
        }
    }

    private void installWebActivityHook() throws ReflectiveOperationException {
        Method onCreate = host.method("com.huawei.watchface.api.WebViewActivity", "onCreate",
                void.class, android.os.Bundle.class);
        host.add(onCreate, "watchface.web_activity", chain -> {
            if (!closed && chain.getThisObject() instanceof Activity activity) {
                webActivityRef = new WeakReference<>(activity);
            }
            return chain.proceed();
        }, true);
        try {
            Method onDestroy = host.method("com.huawei.watchface.api.WebViewActivity", "onDestroy", void.class);
            host.add(onDestroy, "watchface.web_activity_destroy", chain -> {
                if (!closed && chain.getThisObject() instanceof Activity destroyed) {
                    Activity current = webActivityRef.get();
                    if (current == destroyed) {
                        webActivityRef = new WeakReference<>(null);
                    }
                }
                return chain.proceed();
            }, true);
        } catch (ReflectiveOperationException ignored) {
            // onDestroy may be inherited from base Activity without override; WeakReference still prevents leaks.
        }
    }

    private void installInstallResultHook(WatchFaceSymbolResolver.Symbols symbols)
            throws ReflectiveOperationException {
        String callbackClass = !empty(symbols.installCallbackClass())
                ? symbols.installCallbackClass()
                : "com.huawei.watchface.api.HwWatchFaceManager$4";
        Method onResponse = host.method(callbackClass, "onResponse", void.class, int.class, Object.class);
        host.add(onResponse, "watchface.install_result", chain -> {
            Object arg0 = chain.getArg(0);
            Object result = chain.proceed();
            if (closed || !(arg0 instanceof Integer code)) return result;
            if (code == 103) {
                if (designerInstallInFlight.compareAndSet(true, false)) {
                    onDesignerInstallCompleted(true, 103);
                    return result;
                }
                int session = pendingTrialSession.getAndSet(0);
                if (session > 0 && dumpEnabled && autoInstallEnabled) {
                    cancelPendingFallback();
                    ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_TRIGGERED session=" + session);
                    scheduleTrigger(session, TRIGGER_DELAY_MS);
                }
            } else if (code == 106 || code == 100014) {
                if (designerInstallInFlight.compareAndSet(true, false)) {
                    onDesignerInstallCompleted(false, code);
                } else {
                    int canceled = pendingTrialSession.getAndSet(0);
                    if (canceled > 0) {
                        cancelPendingFallback();
                        waitingCaptureSession.compareAndSet(canceled, 0);
                        ProbeLog.info("WATCHFACE_TRIAL_ABORTED code=" + code + " session=" + canceled);
                    }
                }
            }
            return result;
        }, true);
    }

    private void installDesignerDialogHook() throws ReflectiveOperationException {
        Method hideDialog = host.method("com.huawei.watchface.api.HwWatchFaceManager",
                "hideDesignerInstallDialog", void.class, int.class);
        host.add(hideDialog, "watchface.designer_dialog", chain -> {
            Object arg0 = chain.getArg(0);
            Object result = chain.proceed();
            if (!closed && arg0 instanceof Integer code && designerInstallInFlight.compareAndSet(true, false)) {
                boolean ok = code == 103 || code == 0;
                onDesignerInstallCompleted(ok, code);
            }
            return result;
        }, true);
    }

    private void onDesignerInstallCompleted(boolean success, int code) {
        cancelPendingFastSettle();
        settleFastInterceptCallback(success ? 103 : code);
        if (success) {
            String title = lastDisplayTitle;
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_SUCCESS name=" + lastFaceName);
            showToast(title.isEmpty() ? "本地表盘安装成功" : "本地表盘安装成功：" + title);
        } else {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_HOST_ERROR code=" + code);
            showToast("本地表盘安装失败（错误码 " + code + "）");
        }
    }

    private void settleFastInterceptCallback(int code) {
        Object cb = fastInterceptCallbackRef.get();
        fastInterceptCallbackRef = new WeakReference<>(null);
        if (cb == null) return;
        mainHandler.post(() -> {
            if (closed) return;
            try {
                Method onResponse = cb.getClass().getMethod("onResponse", int.class, Object.class);
                onResponse.invoke(cb, code, "");
                ProbeLog.info("WATCHFACE_FAST_H5_SETTLED code=" + code);
            } catch (Throwable error) {
                ProbeLog.info("WATCHFACE_FAST_H5_SETTLE_FAILED " + errorSummary(error));
            }
        });
    }

    /**
     * Arms designer install for the current trial start.
     * Deduplicates the second operateDevice(5) call emitted by Health after file transfer completes.
     * Returns true only when experimental fast-install intercepts the trial transfer directly.
     */
    private boolean armOrFastInstall(Object trialCallback) {
        long now = SystemClock.elapsedRealtime();

        // Health invokes operateDevice(op=5) twice for one trial: before transfer (returns 105)
        // and after transfer (returns 103). Reuse the active session instead of resetting armedAt.
        int existing = pendingTrialSession.get();
        if (existing > 0 && now - sessionArmedAt < SAME_TRIAL_DEDUP_MS && !fastInstallEnabled) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_REUSED session=" + existing);
            return false;
        }

        int session = installSession.incrementAndGet();
        sessionArmedAt = now;
        designerInstallInFlight.set(false);
        cancelPendingTasks();

        boolean fresh = isFreshCapture(now);
        if (fastInstallEnabled && fresh && activeWebActivity() != null) {
            pendingTrialSession.set(0);
            fastInterceptCallbackRef = new WeakReference<>(trialCallback);
            ProbeLog.info("WATCHFACE_DESIGNER_FAST_INSTALL session=" + session);
            scheduleTrigger(session, FAST_INSTALL_DELAY_MS);
            return true;
        }

        fastInterceptCallbackRef = new WeakReference<>(null);
        pendingTrialSession.set(session);
        Runnable fallback = () -> {
            if (closed || !dumpEnabled || !autoInstallEnabled) return;
            if (pendingTrialSession.compareAndSet(session, 0)) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_FALLBACK session=" + session);
                triggerDesignerInstall(session);
            }
        };
        synchronized (this) {
            pendingFallbackTask = fallback;
        }
        mainHandler.postDelayed(fallback, FALLBACK_TIMEOUT_MS);
        ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_ARMED session=" + session);
        return false;
    }

    private void scheduleTrigger(int session, long delayMs) {
        Runnable task = () -> {
            if (closed || !dumpEnabled || !autoInstallEnabled) return;
            if (session != installSession.get()) return;
            triggerDesignerInstall(session);
        };
        synchronized (this) {
            if (pendingTriggerTask != null) mainHandler.removeCallbacks(pendingTriggerTask);
            pendingTriggerTask = task;
        }
        mainHandler.postDelayed(task, delayMs);
    }

    private void triggerDesignerInstall(int session) {
        if (closed || !dumpEnabled || !autoInstallEnabled) return;
        if (session != installSession.get()) return;
        if (isFreshCapture(SystemClock.elapsedRealtime())) {
            runDesignerInstall(session);
            return;
        }
        waitingCaptureSession.set(session);
        Runnable timeout = () -> {
            if (waitingCaptureSession.compareAndSet(session, 0)) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_FRESH_CAPTURE session=" + session);
                showToast("未捕获到新的表盘文件，请重新点击试用");
            }
        };
        synchronized (this) {
            if (pendingWaitTimeoutTask != null) mainHandler.removeCallbacks(pendingWaitTimeoutTask);
            pendingWaitTimeoutTask = timeout;
        }
        mainHandler.postDelayed(timeout, WAIT_CAPTURE_TIMEOUT_MS);
    }

    private boolean isFreshCapture(long now) {
        File file = lastCachedFile;
        return !lastCaptureConsumed.get()
                && now - lastCaptureAt <= FRESH_CAPTURE_WINDOW_MS
                && file != null && file.isFile() && file.length() > 0;
    }

    private Activity activeWebActivity() {
        Activity hostActivity = webActivityRef.get();
        if (hostActivity == null) return null;
        if (hostActivity.isDestroyed() || hostActivity.isFinishing()) {
            webActivityRef = new WeakReference<>(null);
            return null;
        }
        return hostActivity;
    }

    private void runDesignerInstall(int session) {
        if (closed || !dumpEnabled || !autoInstallEnabled) return;
        if (session != installSession.get()) return;
        File file = lastCachedFile;
        String name = lastFaceName;
        String title = lastDisplayTitle;
        if (file == null || !file.isFile() || file.length() <= 0 || name == null || name.isEmpty()) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_FACE");
            settleFastInterceptCallback(106);
            return;
        }
        Activity hostActivity = activeWebActivity();
        if (hostActivity == null) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_ACTIVITY");
            settleFastInterceptCallback(106);
            showToast("表盘已保存，但表盘市场页面已关闭，未自动安装");
            return;
        }
        try {
            WatchFaceSymbolResolver.Symbols symbols = resolvedSymbols;
            String helperClassName = symbols != null && !empty(symbols.designerHelperClass())
                    ? symbols.designerHelperClass()
                    : "com.huawei.watchface.g2";
            String instanceMethodName = symbols != null && !empty(symbols.designerInstanceMethod())
                    ? symbols.designerInstanceMethod()
                    : "b";
            String installMethodName = symbols != null && !empty(symbols.designerInstallMethod())
                    ? symbols.designerInstallMethod()
                    : "b";

            Class<?> helperClass = host.type(helperClassName);
            Object helper = helperClass.getMethod(instanceMethodName, android.content.Context.class)
                    .invoke(null, application);
            if (helper == null) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_HELPER");
                settleFastInterceptCallback(106);
                return;
            }
            Method install = helperClass.getMethod(installMethodName, Activity.class, String.class, Uri.class);
            lastCaptureConsumed.set(true);
            designerInstallInFlight.set(true);
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_SEND name=" + name + " bytes=" + file.length());
            showToast(title.isEmpty() ? "正在推送本地表盘..." : "正在推送本地表盘：" + title);
            install.invoke(helper, hostActivity, name, Uri.fromFile(file));
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_RETURNED");
            if (fastInterceptCallbackRef.get() != null) {
                scheduleFastH5Settle();
            }
        } catch (Throwable error) {
            designerInstallInFlight.set(false);
            settleFastInterceptCallback(106);
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_ERROR " + errorSummary(error));
            showToast("自动安装失败，可在表盘市场手动添加已保存的 .hwt");
        }
    }

    private void scheduleFastH5Settle() {
        Runnable task = () -> {
            if (!closed && fastInterceptCallbackRef.get() != null) {
                settleFastInterceptCallback(103);
            }
        };
        synchronized (this) {
            if (pendingFastSettleTask != null) mainHandler.removeCallbacks(pendingFastSettleTask);
            pendingFastSettleTask = task;
        }
        mainHandler.postDelayed(task, FAST_H5_SETTLE_DELAY_MS);
    }

    private void showToast(String message) {
        if (closed || !notifyEnabled || message == null || message.isEmpty()) return;
        mainHandler.post(() -> {
            if (closed) return;
            try {
                Toast.makeText(application, "WatchLink：" + message, Toast.LENGTH_SHORT).show();
            } catch (RuntimeException ignored) {
            }
        });
    }

    private void cancelPendingFallback() {
        synchronized (this) {
            if (pendingFallbackTask != null) {
                mainHandler.removeCallbacks(pendingFallbackTask);
                pendingFallbackTask = null;
            }
        }
    }

    private void cancelPendingWaitTimeout() {
        synchronized (this) {
            if (pendingWaitTimeoutTask != null) {
                mainHandler.removeCallbacks(pendingWaitTimeoutTask);
                pendingWaitTimeoutTask = null;
            }
        }
    }

    private void cancelPendingFastSettle() {
        synchronized (this) {
            if (pendingFastSettleTask != null) {
                mainHandler.removeCallbacks(pendingFastSettleTask);
                pendingFastSettleTask = null;
            }
        }
    }

    private void cancelPendingTasks() {
        synchronized (this) {
            if (pendingFallbackTask != null) {
                mainHandler.removeCallbacks(pendingFallbackTask);
                pendingFallbackTask = null;
            }
            if (pendingTriggerTask != null) {
                mainHandler.removeCallbacks(pendingTriggerTask);
                pendingTriggerTask = null;
            }
            if (pendingWaitTimeoutTask != null) {
                mainHandler.removeCallbacks(pendingWaitTimeoutTask);
                pendingWaitTimeoutTask = null;
            }
            if (pendingFastSettleTask != null) {
                mainHandler.removeCallbacks(pendingFastSettleTask);
                pendingFastSettleTask = null;
            }
        }
        waitingCaptureSession.set(0);
    }

    private void refresh() {
        if (closed) return;
        boolean forceTrial = false;
        boolean dump = false;
        boolean autoInstall = true;
        boolean fastInstall = false;
        boolean notify = true;
        String directory = "";
        if (remote != null) {
            try {
                forceTrial = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_FORCE_TRIAL_ENABLED, false);
                dump = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_DUMP_ENABLED, false);
                autoInstall = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_AUTO_INSTALL_ENABLED, true);
                fastInstall = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_FAST_INSTALL_ENABLED, false);
                notify = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_NOTIFY_ENABLED, true);
                String value = remote.getString(WatchLinkPrefs.KEY_WATCHFACE_DUMP_DIR, "");
                directory = value == null ? "" : value.trim();
            } catch (RuntimeException ignored) {
                // Keep defaults if remote prefs are temporarily unavailable.
            }
        }
        forceTrialEnabled = forceTrial;
        dumpEnabled = dump;
        autoInstallEnabled = autoInstall;
        fastInstallEnabled = fastInstall;
        notifyEnabled = notify;
        dumpDirUri = directory;
        if (!dumpEnabled || !autoInstallEnabled) {
            pendingTrialSession.set(0);
            cancelPendingTasks();
        }
    }

    static File resolveTreeDirectory(String treeUri) {
        return WatchFaceFileCatalog.resolveTreeDirectory(treeUri);
    }

    private static String[] extractSources(ApplicationInfo info) {
        if (info == null || info.sourceDir == null) return new String[0];
        String[] splits = info.splitSourceDirs;
        String[] out = new String[1 + (splits == null ? 0 : splits.length)];
        out[0] = info.sourceDir;
        if (splits != null) System.arraycopy(splits, 0, out, 1, splits.length);
        return out;
    }

    private static String errorSummary(Throwable error) {
        if (error == null) return "unknown";
        String msg = error.getMessage();
        return msg == null || msg.isEmpty()
                ? error.getClass().getSimpleName()
                : error.getClass().getSimpleName() + ": " + msg;
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        installSession.incrementAndGet();
        pendingTrialSession.set(0);
        designerInstallInFlight.set(false);
        fastInterceptCallbackRef = new WeakReference<>(null);
        cancelPendingTasks();
        webActivityRef = new WeakReference<>(null);
        if (remote != null) {
            try {
                remote.unregisterOnSharedPreferenceChangeListener(listener);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
