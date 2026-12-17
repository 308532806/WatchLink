package io.github.watchlink.xposed;

import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.setup.WatchLinkPrefs;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Merges HookUtils' watch-face trial helpers into WatchLink for Health main process:
 * 1. force-enables the trial entry (HwWatchFaceTryOutManager support + BtManager support)
 *    and turns the start-trial click into dealTryoutWatchPaidSuccess;
 * 2. saves the decrypted .hwt before FilePuller deletes the downloaded temporary file.
 * No version warning or "ID is 0" dialog is installed.
 */
final class WatchFaceTrialBridge implements AutoCloseable {
    private final HealthPurificationBridge host;
    private final Application application;
    private final SharedPreferences remote;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener;
    private final String[] sources;
    private volatile boolean closed;
    private volatile boolean forceTrialEnabled;
    private volatile boolean dumpEnabled;
    private volatile String dumpDirUri = "";
    private final ThreadLocal<Boolean> normalOperateBypass = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final Handler trialRefreshHandler = new Handler(Looper.getMainLooper());
    private volatile int trialRefreshGeneration;
    private Runnable trialRefreshTask;
    private Runnable trialKeepAliveTask;
    private Object trialRefreshManager;
    private Object trialRefreshInfo;
    private String trialRefreshSignature = "";
    private String trialRefreshId = "";
    private int trialRefreshCount;
    private Method trialGetSignature;
    private Method trialSetSignature;
    private Method trialGetTryOutName;
    private Method trialOperate;
    private final java.util.concurrent.atomic.AtomicBoolean localProbeSent =
            new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean designerScheduled =
            new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean designerPending =
            new java.util.concurrent.atomic.AtomicBoolean();
    private volatile long designerArmedAt;
    private volatile long lastCaptureAt;
    private volatile byte[] lastFaceBytes;
    private volatile String lastFaceName = "";
    private volatile Object webActivity;
    private Method localSetId;
    private Method localSetVersion;
    private Method localSetName;
    private Method localSetSize;
    private Method localSetType;
    private Method localSetScreen;
    private Method localSetTag;
    private Method localSetExpand;
    private Method localSetSignature;
    private Method localGetType;
    private Method localGetScreen;
    private Method localGetSize;
    private Method localGetExpand;

    WatchFaceTrialBridge(HealthPurificationBridge host, Application app, SharedPreferences remote) {
        this.host = host;
        this.application = app;
        this.remote = remote;
        this.sources = extractSources(app.getApplicationInfo());
        this.listener = (prefs, key) -> {
            if (closed) return;
            if (key == null
                    || WatchLinkPrefs.KEY_WATCHFACE_FORCE_TRIAL_ENABLED.equals(key)
                    || WatchLinkPrefs.KEY_WATCHFACE_DUMP_ENABLED.equals(key)
                    || WatchLinkPrefs.KEY_WATCHFACE_DUMP_DIR.equals(key)) {
                refresh();
            }
        };
        refresh();
    }

    void install() {
        synchronized (this) {
            if (closed) return;
            if (remote != null) {
                try { remote.registerOnSharedPreferenceChangeListener(listener); }
                catch (RuntimeException error) { host.failure("WATCHFACE_PREFS_LISTENER", error); }
            }
        }
        refresh();
        if (closed) return;
        try {
            ApkSymbolCache cache = new ApkSymbolCache(application, "watchface");
            WatchFaceSymbolResolver.Symbols symbols =
                    WatchFaceSymbolResolver.resolve(host.loader, cache, sources);
            if (symbols == null) {
                host.failure("WATCHFACE_SYMBOLS", new NoSuchMethodException("WatchFace symbols unavailable"));
                return;
            }
            ProbeLog.info("HEALTH_PURIFY_WATCHFACE_SYMBOLS source=" + symbols.source());
            if (closed) return;
            try {
                installTrialKeepAlive(symbols);
            } catch (Throwable error) {
                ProbeLog.info("WATCHFACE_KEEPALIVE_INIT_FAILED "
                        + error.getClass().getSimpleName());
            }
            host.attempt("WATCHFACE_NORMAL_INSTALL", () -> installNormalInstall(symbols));
            host.attempt("WATCHFACE_FORCE_TRIAL_START", () -> installForceTrial(symbols));
            host.attempt("WATCHFACE_FORCE_TRIAL_SUPPORT", () -> installForceSupport(symbols));
            host.attempt("WATCHFACE_DUMP", () -> installDump(symbols));
            host.attempt("WATCHFACE_WEB_ACTIVITY", () -> installWebActivityHook());
            host.attempt("WATCHFACE_INSTALL_RESULT", () -> installInstallResultHook());
        } catch (RuntimeException | LinkageError error) {
            host.failure("WATCHFACE_RESOLVE", error);
        }
    }

    private void installForceTrial(WatchFaceSymbolResolver.Symbols symbols) throws ReflectiveOperationException {
        if (empty(symbols.tryOutClass()) || empty(symbols.startMethod()) || empty(symbols.paidMethod()))
            throw new NoSuchMethodException("Watchface force-trial symbols unavailable");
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
                || empty(symbols.btManagerClass()) || empty(symbols.btSupportMethod()))
            throw new NoSuchMethodException("Watchface try-out support symbols unavailable");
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
        if (empty(symbols.btManagerClass()) || empty(symbols.btOperateMethod())
                || empty(symbols.signatureClass()) || empty(symbols.signatureMethod()))
            throw new NoSuchMethodException("Watchface normal install symbols unavailable");
        Class<?> info = host.type("com.huawei.watchface.mvp.model.datatype.WatchResourcesInfo");
        Class<?> callback = host.type("com.huawei.watchface.utils.callback.IBaseResponseCallback");
        Method operate = host.method(symbols.btManagerClass(), symbols.btOperateMethod(), void.class,
                info, int.class, callback, boolean.class, boolean.class);
        Method requestSignature = host.method(symbols.signatureClass(), symbols.signatureMethod(),
                boolean.class, String.class, String.class, int.class, boolean.class);
        ProbeLog.info("WATCHFACE_STAGE resolve_begin");
        trialGetSignature = host.method(info.getName(), "getWatchfaceSignature", String.class);
        trialSetSignature = host.method(info.getName(), "setWatchfaceSignature", void.class, String.class);
        trialGetTryOutName = host.method(symbols.btManagerClass(),
                "getTryOutWatchFacePackageName", String.class);
        Class<?> resources = info;
        localGetType = host.method(resources.getName(), "getWatchInfoType", int.class);
        localGetScreen = host.method(resources.getName(), "getWatchScreen", String.class);
        localGetSize = host.method(resources.getName(), "getWatchInfoSize", int.class);
        localGetExpand = host.method(resources.getName(), "getWatchExpandType", int.class);
        localSetId = host.method(resources.getName(), "setWatchInfoId", void.class, String.class);
        localSetVersion = host.method(resources.getName(), "setWatchInfoVersion", void.class, String.class);
        localSetName = host.method(resources.getName(), "setWatchInfoName", void.class, String.class);
        localSetSize = host.method(resources.getName(), "setWatchInfoSize", void.class, int.class);
        localSetType = host.method(resources.getName(), "setWatchInfoType", void.class, int.class);
        localSetScreen = host.method(resources.getName(), "setWatchScreen", void.class, String.class);
        localSetTag = host.method(resources.getName(), "setWatchfaceTag", void.class, int.class);
        localSetExpand = host.method(resources.getName(), "setWatchExpandType", void.class, int.class);
        localSetSignature = host.method(resources.getName(), "setWatchfaceSignature", void.class, String.class);
        ProbeLog.info("WATCHFACE_STAGE resolve_done");
        ProbeLog.info("WATCHFACE_STAGE sig_hook_begin");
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
        ProbeLog.info("WATCHFACE_STAGE sig_hook_done");
        ProbeLog.info("WATCHFACE_STAGE apply_hook_begin");
        host.add(operate, "watchface.normal_apply", chain -> {
            Object opArgPre = chain.getArg(1);
            boolean trialStart = opArgPre instanceof Integer && ((Integer) opArgPre) == 5;
            if (trialStart && !closed && dumpEnabled) scheduleDesignerInstall();
            if (closed || !forceTrialEnabled || normalOperateBypass.get()) return chain.proceed();
            Object opArg = chain.getArg(1);
            if (!(opArg instanceof Integer op) || op != 5) return chain.proceed();
            normalOperateBypass.set(Boolean.TRUE);
            try {
                Object result = operate.invoke(chain.getThisObject(), chain.getArg(0), 1,
                        chain.getArg(2), chain.getArg(3), chain.getArg(4));
                host.hit("watchface_normal_apply");
                armTrialRefresh(chain.getThisObject(), chain.getArg(0), operate);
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
        ProbeLog.info("WATCHFACE_STAGE apply_hook_done");
    }

    private void armTrialRefresh(Object manager, Object info, Method operate) {
        try {
            if (closed || !forceTrialEnabled || manager == null || info == null) return;
            Object signatureValue = trialGetSignature.invoke(info);
            String signature = signatureValue instanceof String ? (String) signatureValue : "";
            if (signature.isEmpty()) {
                ProbeLog.info("WATCHFACE_REFRESH_NO_SIGNATURE");
                return;
            }
            Method getId = info.getClass().getMethod("getWatchInfoId");
            Method getVersion = info.getClass().getMethod("getWatchInfoVersion");
            Object id = getId.invoke(info);
            Object version = getVersion.invoke(info);
            if (!(id instanceof String) || !(version instanceof String)) return;
            synchronized (this) {
                if (trialRefreshTask != null) trialRefreshHandler.removeCallbacks(trialRefreshTask);
                trialRefreshGeneration++;
                final int generation = trialRefreshGeneration;
                trialRefreshManager = manager;
                trialRefreshInfo = info;
                trialRefreshSignature = signature;
                trialRefreshId = id + "_" + version;
                trialOperate = operate;
                trialRefreshCount = 0;
                trialRefreshTask = () -> runTrialRefresh(generation);
                trialRefreshHandler.postDelayed(trialRefreshTask, 120000L);
                ProbeLog.info("WATCHFACE_REFRESH_ARMED id=" + trialRefreshId
                        + " sigLen=" + signature.length());
            }
            if (localProbeSent.compareAndSet(false, true)) {
                probeLocalInstall(manager, info, operate);
            }
        } catch (Throwable error) {
            ProbeLog.info("WATCHFACE_REFRESH_ARM_FAILED " + error);
        }
    }

    private void probeLocalInstall(Object manager, Object info, Method operate) {
        try {
            java.lang.reflect.Constructor<?> ctor = info.getClass().getDeclaredConstructor();
            try {
                ctor.setAccessible(true);
            } catch (RuntimeException ignored) {
                // already accessible
            }
            Object local = ctor.newInstance();
            String id = "2" + String.format(java.util.Locale.US, "%08d", 1001);
            localSetId.invoke(local, id);
            localSetVersion.invoke(local, "1.0.0");
            localSetName.invoke(local, "WatchLink Local Probe");
            localSetSignature.invoke(local, "");
            localSetTag.invoke(local, 0);
            Object type = localGetType.invoke(info);
            if (type instanceof Integer value) localSetType.invoke(local, value);
            Object screen = localGetScreen.invoke(info);
            if (screen instanceof String value) localSetScreen.invoke(local, value);
            Object size = localGetSize.invoke(info);
            if (size instanceof Integer value) localSetSize.invoke(local, value);
            Object expand = localGetExpand.invoke(info);
            if (expand instanceof Integer value) localSetExpand.invoke(local, value);
            ProbeLog.info("WATCHFACE_LOCAL_PROBE_SEND id=" + id);
            operate.invoke(manager, local, 1, null, false, false);
            ProbeLog.info("WATCHFACE_LOCAL_PROBE_RETURNED id=" + id);
        } catch (Throwable error) {
            ProbeLog.info("WATCHFACE_LOCAL_PROBE_FAILED " + error);
        }
    }

    private void runTrialRefresh(int generation) {
        if (closed || !forceTrialEnabled || generation != trialRefreshGeneration) return;
        try {
            Object manager = trialRefreshManager;
            Object info = trialRefreshInfo;
            if (manager == null || info == null || trialOperate == null) return;
            Object trialValue = trialGetTryOutName == null ? null : trialGetTryOutName.invoke(manager);
            String currentTrial = trialValue instanceof String ? (String) trialValue : "";
            if (currentTrial.isEmpty()) {
                ProbeLog.info("WATCHFACE_REFRESH_STOP reason=no_trial id="
                        + trialRefreshId + " n=" + trialRefreshCount);
                return;
            }
            Object currentSignature = trialGetSignature.invoke(info);
            if (!(currentSignature instanceof String) || ((String) currentSignature).isEmpty()) {
                trialSetSignature.invoke(info, trialRefreshSignature);
            }
            trialRefreshCount++;
            trialOperate.invoke(manager, info, 1, null, false, false);
            ProbeLog.info("WATCHFACE_REFRESH_SENT n=" + trialRefreshCount
                    + " id=" + trialRefreshId + " trial=" + currentTrial);
            synchronized (this) {
                if (!closed && generation == trialRefreshGeneration && trialRefreshTask != null) {
                    trialRefreshHandler.postDelayed(trialRefreshTask, 120000L);
                }
            }
        } catch (Throwable error) {
            ProbeLog.info("WATCHFACE_REFRESH_FAILED " + error);
        }
    }

    private void installTrialKeepAlive(WatchFaceSymbolResolver.Symbols symbols)
            throws ReflectiveOperationException {
        if (empty(symbols.btManagerClass()))
            throw new NoSuchMethodException("Watchface keepalive symbols unavailable");
        Class<?> info = host.type("com.huawei.watchface.mvp.model.datatype.WatchResourcesInfo");
        Class<?> callback = host.type("com.huawei.watchface.utils.callback.IBaseResponseCallback");
        Class<?> managerClass = host.type(symbols.btManagerClass());
        Method getInstance = host.method(symbols.btManagerClass(), "getInstance", managerClass,
                android.content.Context.class);
        Method getInfo = host.method(symbols.btManagerClass(), "getTryOutWatchFaceInfo", info);
        Method getTrialName = host.method(symbols.btManagerClass(),
                "getTryOutWatchFacePackageName", String.class);
        Method operate = host.method(symbols.btManagerClass(), "operateDevice", void.class,
                info, int.class, callback);
        synchronized (this) {
            if (trialKeepAliveTask != null) trialRefreshHandler.removeCallbacks(trialKeepAliveTask);
            final int generation = ++trialRefreshGeneration;
            trialKeepAliveTask = new Runnable() {
                private long lastSent;
                private String lastTrial = "";
                private int sent;

                @Override public void run() {
                    if (closed || generation != trialRefreshGeneration) return;
                    try {
                        if (forceTrialEnabled) {
                            Object activeManager = getInstance.invoke(null, application);
                            if (activeManager == null) {
                                ProbeLog.info("WATCHFACE_KEEPALIVE_NO_MANAGER");
                            } else {
                                Object value = getTrialName.invoke(activeManager);
                                String trial = value instanceof String ? (String) value : "";
                                if (!trial.isEmpty()) {
                                    long now = android.os.SystemClock.elapsedRealtime();
                                    if (!trial.equals(lastTrial)) {
                                        lastTrial = trial;
                                        lastSent = now;
                                        sent = 0;
                                        ProbeLog.info("WATCHFACE_KEEPALIVE_DETECTED id=" + trial);
                                    } else if (now - lastSent >= 180000L) {
                                        Object infoObject = getInfo.invoke(activeManager);
                                        if (infoObject != null) {
                                            operate.invoke(activeManager, infoObject, 5, (Object) null);
                                            lastSent = now;
                                            sent++;
                                            ProbeLog.info("WATCHFACE_KEEPALIVE_SENT id=" + trial
                                                    + " n=" + sent);
                                        }
                                    }
                                } else if (!lastTrial.isEmpty()) {
                                    ProbeLog.info("WATCHFACE_KEEPALIVE_CLEARED id=" + lastTrial);
                                    lastTrial = "";
                                    lastSent = 0;
                                    sent = 0;
                                }
                            }
                        }
                    } catch (Throwable error) {
                        ProbeLog.info("WATCHFACE_KEEPALIVE_FAILED "
                                + error.getClass().getSimpleName());
                    }
                    synchronized (WatchFaceTrialBridge.this) {
                        if (!closed && generation == trialRefreshGeneration
                                && trialKeepAliveTask != null) {
                            trialRefreshHandler.postDelayed(trialKeepAliveTask, 15000L);
                        }
                    }
                }
            };
            trialRefreshHandler.postDelayed(trialKeepAliveTask, 10000L);
            ProbeLog.info("WATCHFACE_KEEPALIVE_READY");
        }
    }

    private void installDump(WatchFaceSymbolResolver.Symbols symbols) throws ReflectiveOperationException {
        if (empty(symbols.filePullerClass()) || empty(symbols.deleteFileMethod())
                || empty(symbols.decryptClass()) || empty(symbols.decryptMethod()))
            throw new NoSuchMethodException("Watchface dump symbols unavailable");
        Method delete = host.method(symbols.filePullerClass(), symbols.deleteFileMethod(),
                void.class, String.class);
        Method decrypt = host.method(symbols.decryptClass(), symbols.decryptMethod(),
                byte[].class, File.class);
        if (!Modifier.isStatic(decrypt.getModifiers()))
            throw new NoSuchMethodException("Watchface decrypt method is not static");
        host.add(delete, "watchface.dump.delete", chain -> {
            if (!closed) {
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
        String outputName;
        if (name.endsWith(".tmp") && name.length() > 4) {
            outputName = name.substring(0, name.length() - 4) + ".hwt";
        } else if (name.endsWith(".hwt")) {
            outputName = name;
        } else {
            outputName = name + ".hwt";
        }
        byte[] bytes = (byte[]) decrypt.invoke(null, source);
        if (bytes == null || bytes.length == 0) {
            host.event("WATCHFACE_DUMP_EMPTY");
            return;
        }
        lastFaceName = outputName;
        lastFaceBytes = bytes;
        lastCaptureAt = android.os.SystemClock.elapsedRealtime();
        ProbeLog.info("WATCHFACE_CAPTURED name=" + outputName + " bytes=" + bytes.length);
        if (!dumpEnabled) return;
        writeDump(bytes, outputName);
    }

    private void writeDump(byte[] bytes, String outputName) {
        File directory = resolveTreeDirectory(dumpDirUri);
        if (directory == null) {
            try {
                File base = application.getExternalFilesDir(null);
                if (base != null) directory = new File(base, "WatchLink");
            } catch (RuntimeException ignored) {
            }
        }
        if (directory == null) {
            host.event("WATCHFACE_DUMP_UNSUPPORTED_DIR");
            return;
        }
        if (!directory.exists() && !directory.mkdirs() && !directory.exists()) {
            host.event("WATCHFACE_DUMP_MKDIR_FAILED");
            return;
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
                return;
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                host.event("WATCHFACE_DUMP_RENAME_FAILED");
                return;
            }
            host.event("WATCHFACE_DUMP_OK file=" + outputName);
        } catch (IOException error) {
            host.failure("WATCHFACE_DUMP", error);
        }
    }

    private void installWebActivityHook() throws ReflectiveOperationException {
        Method onCreate = host.method("com.huawei.watchface.api.WebViewActivity", "onCreate",
                void.class, android.os.Bundle.class);
        host.add(onCreate, "watchface.web_activity", chain -> {
            if (!closed) webActivity = chain.getThisObject();
            return chain.proceed();
        }, true);
        ProbeLog.info("WATCHFACE_WEB_ACTIVITY_READY");
    }

    private void installInstallResultHook() throws ReflectiveOperationException {
        Method onResponse = host.method("com.huawei.watchface.api.HwWatchFaceManager$4",
                "onResponse", void.class, int.class, Object.class);
        host.add(onResponse, "watchface.install_result", chain -> {
            Object arg0 = chain.getArg(0);
            Object result = chain.proceed();
            if (!closed && dumpEnabled && arg0 instanceof Integer code && code == 103
                    && designerPending.compareAndSet(true, false)) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_TRIGGERED");
                trialRefreshHandler.postDelayed(() -> {
                    if (closed) return;
                    try {
                        runDesignerInstallWhenFresh();
                    } catch (Throwable error) {
                        ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_FAILED "
                                + error.getClass().getSimpleName());
                    }
                }, 3000L);
            }
            return result;
        }, true);
        ProbeLog.info("WATCHFACE_INSTALL_RESULT_READY");
    }

    private void scheduleDesignerInstall() {
        if (!designerScheduled.compareAndSet(false, true)) return;
        designerArmedAt = android.os.SystemClock.elapsedRealtime();
        designerPending.set(true);
        trialRefreshHandler.postDelayed(() -> {
            if (designerPending.compareAndSet(true, false)) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_FALLBACK");
                try {
                    runDesignerInstallWhenFresh();
                } catch (Throwable error) {
                    ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_FAILED "
                            + error.getClass().getSimpleName());
                } finally {
                    designerScheduled.set(false);
                }
            }
        }, 45000L);
        ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_ARMED");
    }

    private void runDesignerInstallWhenFresh() {
        if (closed || !dumpEnabled) return;
        designerScheduled.set(false);
        long armed = designerArmedAt;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean fresh = lastCaptureAt >= armed - 8000L && lastFaceBytes != null;
        if (!fresh) {
            if (now - armed > 60000L) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_FRESH_CAPTURE");
                return;
            }
            designerScheduled.set(true);
            trialRefreshHandler.postDelayed(() -> {
                try {
                    runDesignerInstallWhenFresh();
                } catch (Throwable error) {
                    ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_FAILED "
                            + error.getClass().getSimpleName());
                }
            }, 800L);
            return;
        }
        runDesignerInstall();
    }

    private void runDesignerInstall() {
        if (closed || !dumpEnabled) return;
        byte[] bytes = lastFaceBytes;
        String name = lastFaceName;
        if (bytes == null || bytes.length == 0 || name == null || name.isEmpty()) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_FACE");
            return;
        }
        Object activity = webActivity;
        if (!(activity instanceof android.app.Activity)) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_ACTIVITY");
            return;
        }
        android.app.Activity hostActivity = (android.app.Activity) activity;
        if (hostActivity.isDestroyed() || hostActivity.isFinishing()) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_ACTIVITY_GONE");
            webActivity = null;
            return;
        }
        try {
            File dir = new File(application.getCacheDir(), "watchlink");
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_DIR");
                return;
            }
            File file = new File(dir, name);
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            Class<?> helperClass = host.type("com.huawei.watchface.g2");
            Object helper = helperClass.getMethod("b", android.content.Context.class)
                    .invoke(null, application);
            if (helper == null) {
                ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_NO_HELPER");
                return;
            }
            Method install = helperClass.getMethod("b", android.app.Activity.class,
                    String.class, Uri.class);
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_SEND name=" + name + " bytes=" + bytes.length);
            install.invoke(helper, hostActivity, name, Uri.fromFile(file));
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_RETURNED");
        } catch (Throwable error) {
            ProbeLog.info("WATCHFACE_DESIGNER_INSTALL_ERROR " + error.getClass().getSimpleName());
        }
    }

    private void refresh() {
        if (closed) return;
        boolean forceTrial = false;
        boolean dump = false;
        String directory = "";
        if (remote != null) {
            try {
                forceTrial = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_FORCE_TRIAL_ENABLED, false);
                dump = remote.getBoolean(WatchLinkPrefs.KEY_WATCHFACE_DUMP_ENABLED, false);
                String value = remote.getString(WatchLinkPrefs.KEY_WATCHFACE_DUMP_DIR, "");
                directory = value == null ? "" : value.trim();
            } catch (RuntimeException ignored) { /* Keep defaults if remote prefs are temporarily unavailable. */ }
        }
        forceTrialEnabled = forceTrial;
        dumpEnabled = dump;
        dumpDirUri = directory;
    }

    static File resolveTreeDirectory(String treeUri) {
        if (treeUri == null || treeUri.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(treeUri);
            if (!"content".equals(uri.getScheme())) return null;
            String authority = uri.getAuthority();
            if ("com.android.externalstorage.documents".equals(authority)) {
                String docId = DocumentsContract.getTreeDocumentId(uri);
                if (docId == null || docId.isEmpty()) return null;
                int colon = docId.indexOf(':');
                if (colon <= 0) return null;
                String volume = docId.substring(0, colon);
                String relative = docId.substring(colon + 1);
                File root = "primary".equalsIgnoreCase(volume)
                        ? Environment.getExternalStorageDirectory()
                        : new File("/storage", volume);
                File directory = relative.isEmpty() ? root : new File(root, relative);
                return canonicalWithin(root, directory);
            }
            if ("com.android.providers.downloads.documents".equals(authority)) {
                String docId = DocumentsContract.getTreeDocumentId(uri);
                if (docId == null) return null;
                if ("downloads".equals(docId)) {
                    return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                }
                if (docId.startsWith("raw:")) {
                    return canonicalWithin(Environment.getExternalStorageDirectory(),
                            new File(docId.substring(4)));
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
        return null;
    }

    private static File canonicalWithin(File root, File candidate) {
        try {
            String rootPath = root.getCanonicalPath();
            String candidatePath = candidate.getCanonicalPath();
            if (!candidatePath.equals(rootPath)
                    && !candidatePath.startsWith(rootPath + File.separator)) return null;
            return new File(candidatePath);
        } catch (IOException error) {
            return null;
        }
    }

    private static String[] extractSources(ApplicationInfo info) {
        if (info == null || info.sourceDir == null) return new String[0];
        String[] splits = info.splitSourceDirs;
        String[] out = new String[1 + (splits == null ? 0 : splits.length)];
        out[0] = info.sourceDir;
        if (splits != null) System.arraycopy(splits, 0, out, 1, splits.length);
        return out;
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        trialRefreshGeneration++;
        if (trialRefreshTask != null) {
            trialRefreshHandler.removeCallbacks(trialRefreshTask);
            trialRefreshTask = null;
        }
        if (trialKeepAliveTask != null) {
            trialRefreshHandler.removeCallbacks(trialKeepAliveTask);
            trialKeepAliveTask = null;
        }
        if (remote != null) {
            try { remote.unregisterOnSharedPreferenceChangeListener(listener); }
            catch (RuntimeException ignored) {}
        }
    }
}
