package io.github.watchlink.xposed;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LongSparseArray;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hooks ColorOS Calendar strong reminders (ForceAlert) to observe ringing start/stop
 * and execute watch STOP (dismiss) / SNOOZE (5-minute delay) actions across all UI modes:
 * LockScreen activity, unlocked floating top window, Fluid Cloud card, and listener fallback.
 */
@RequiresApi(34)
final class CalendarLiveBridge implements CalendarDailyAlarms.ActionExecutor {
    private static final String NOTIFICATION_INFO_INTERFACE = "com.android.calendar.alerts.INotificationInfo";
    private static final String TASK_NOTIFICATION_INFO_CLASS = "com.android.calendar.alerts.TaskNotificationInfo";
    private static final String TODO_FALLBACK_TITLE = "待办提醒";
    private static final long VERIFY_TIMEOUT_MS = 2_500L;

    private final Context app;
    private final int ownerUid;
    private final CalendarSymbolResolver.Symbols symbols;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "WatchLink-calendar-bridge");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean closed = new AtomicBoolean();

    private final Method titleGetter;
    private final Method targetIdGetter;
    private final Method stopRingNoArgMethod;
    private final Method listenerDismissMethod;
    private final Method listenerSnoozeMethod;
    private final Method lockScreenDismissMethod;
    private final Method lockScreenSnoozeMethod;
    private final Field topWindowInstanceField;
    private final Field topWindowShowingField;
    private final Method topWindowDismissMethod;
    private final Method topWindowSnoozeMethod;
    private final boolean actionsResolved;

    // Calendar 17.9+ layout: service records carry the current INotificationInfo object.
    private final boolean extended;
    private final Class<?> dataBeanClass;
    private final Class<?> listenerInterface;
    private final Class<?> lockScreenClass;
    private final Method isForceAlertMethod;
    private final Field serviceShowingField;
    private final Field serviceRecordsField;
    private final Field recordInfoField;
    private volatile Method stopRingMethod;

    // Optional unobfuscated Fluid Cloud card controls (course strong reminders on ColorOS 16+).
    private Object fluidManagerInstance;
    private Method fluidGetForceCards;
    private Object fluidRingtoneInstance;
    private Method fluidStopRingtone;

    private volatile CalendarDailyAlarms daily;
    private volatile CalendarActionTarget liveTarget;
    private volatile WeakReference<Activity> activeLockScreen = new WeakReference<>(null);
    private volatile CalendarActionTarget pendingTarget;
    private volatile String pendingRun;
    private volatile String pendingAction;

    CalendarLiveBridge(Context app, AlarmObserverInstaller installer, CalendarSymbolResolver.Symbols symbols)
            throws ReflectiveOperationException {
        this.app = app;
        this.ownerUid = installer.ownerUid();
        this.symbols = symbols;
        this.extended = symbols.extended();

        Class<?> dataBean = installer.target(symbols.dataBeanClass());
        this.dataBeanClass = dataBean;
        this.listenerInterface = installer.target(symbols.listenerInterface());
        this.lockScreenClass = installer.target(CalendarSymbolResolver.LOCK_SCREEN);
        Class<?> titleOwner = extended ? installer.target(NOTIFICATION_INFO_INTERFACE) : dataBean;
        this.titleGetter = installer.method(titleOwner, symbols.titleGetter(), String.class, false);
        this.targetIdGetter = installer.method(titleOwner, symbols.targetIdGetter(), long.class, false);

        Method stopNoArg = null, lDismiss = null, lSnooze = null, lockDismiss = null, lockSnooze = null;
        Method topDismiss = null, topSnooze = null;
        Field topInst = null, topShow = null;
        boolean resolved = false;
        if (symbols.actionContractVerified()) {
            try {
                Class<?> controller = installer.target(symbols.controllerClass());
                Class<?> listener = installer.target(symbols.listenerInterface());
                Class<?> lockScreen = installer.target(CalendarSymbolResolver.LOCK_SCREEN);
                Class<?> topWindow = installer.target(symbols.topWindowClass());

                if (!symbols.stopRingNoArgMethod().isEmpty()) {
                    stopNoArg = installer.staticMethod(controller, symbols.stopRingNoArgMethod(), void.class);
                }
                lDismiss = listener.getMethod(symbols.listenerDismissMethod());
                lSnooze = listener.getMethod(symbols.listenerSnoozeMethod());

                lockDismiss = lockScreen.getDeclaredMethod(symbols.lockScreenDismissMethod());
                lockDismiss.setAccessible(true);
                lockSnooze = lockScreen.getDeclaredMethod(symbols.lockScreenSnoozeMethod());
                lockSnooze.setAccessible(true);

                topInst = topWindow.getDeclaredField(symbols.topWindowInstanceField());
                topInst.setAccessible(true);
                topShow = topWindow.getDeclaredField(symbols.topWindowShowingField());
                topShow.setAccessible(true);
                topDismiss = topWindow.getDeclaredMethod(symbols.topWindowDismissMethod());
                topDismiss.setAccessible(true);
                topSnooze = topWindow.getDeclaredMethod(symbols.topWindowSnoozeMethod());
                topSnooze.setAccessible(true);

                resolved = lDismiss.getReturnType() == void.class && lSnooze.getReturnType() == void.class
                        && lockDismiss.getReturnType() == void.class && lockSnooze.getReturnType() == void.class
                        && topDismiss.getReturnType() == void.class && topSnooze.getReturnType() == void.class;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                resolved = false;
            }
        }
        this.stopRingNoArgMethod = stopNoArg;
        this.listenerDismissMethod = lDismiss;
        this.listenerSnoozeMethod = lSnooze;
        this.lockScreenDismissMethod = lockDismiss;
        this.lockScreenSnoozeMethod = lockSnooze;
        this.topWindowInstanceField = topInst;
        this.topWindowShowingField = topShow;
        this.topWindowDismissMethod = topDismiss;
        this.topWindowSnoozeMethod = topSnooze;
        this.actionsResolved = resolved;

        Method forceMethod = null;
        Field showingField = null, recordsField = null, infoField = null;
        if (extended) {
            Class<?> infoType = installer.target(NOTIFICATION_INFO_INTERFACE);
            try {
                Method candidate = infoType.getDeclaredMethod("isForceAlert");
                if (candidate.getReturnType() == boolean.class && candidate.getParameterTypes().length == 0) {
                    candidate.setAccessible(true);
                    forceMethod = candidate;
                }
            } catch (ReflectiveOperationException ignored) {}
            Class<?> controller = installer.target(symbols.controllerClass());
            showingField = controller.getDeclaredField(symbols.serviceShowing());
            showingField.setAccessible(true);
            Class<?> service = installer.target(CalendarSymbolResolver.FORCE_ALERT_SERVICE);
            recordsField = service.getDeclaredField(symbols.serviceRecords());
            recordsField.setAccessible(true);
            Class<?> record = installer.target(symbols.recordClass());
            infoField = record.getDeclaredField(symbols.recordInfo());
            infoField.setAccessible(true);
        }
        this.isForceAlertMethod = forceMethod;
        this.serviceShowingField = showingField;
        this.serviceRecordsField = recordsField;
        this.recordInfoField = infoField;

        resolveOptionalFluidControls(installer);
    }

    private void resolveOptionalFluidControls(AlarmObserverInstaller installer) {
        try {
            Class<?> mgr = installer.target(CalendarSymbolResolver.FLUID_MANAGER);
            Field inst = mgr.getDeclaredField("INSTANCE");
            inst.setAccessible(true);
            fluidManagerInstance = inst.get(null);
            fluidGetForceCards = mgr.getMethod("getForceAlertFluidSeedingCards");
        } catch (ReflectiveOperationException | LinkageError ignored) {
            fluidManagerInstance = null;
            fluidGetForceCards = null;
        }
        try {
            Class<?> ringMgr = installer.target(CalendarSymbolResolver.FLUID_RINGTONE);
            Field inst = ringMgr.getDeclaredField("INSTANCE");
            inst.setAccessible(true);
            fluidRingtoneInstance = inst.get(null);
            fluidStopRingtone = ringMgr.getMethod("stopRingtoneAndVibrate");
        } catch (ReflectiveOperationException | LinkageError ignored) {
            fluidRingtoneInstance = null;
            fluidStopRingtone = null;
        }
    }

    boolean actionsResolved() {
        return symbols.actionContractVerified() && actionsResolved;
    }

    void install(AlarmObserverInstaller installer, HostSettings settings, HostStartupCapture early) throws ReflectiveOperationException {
        Class<?> controller = installer.target(symbols.controllerClass());
        Class<?> listener = installer.target(symbols.listenerInterface());
        Class<?> lockScreen = installer.target(CalendarSymbolResolver.LOCK_SCREEN);

        Method showUi;
        if (extended) {
            Class<?> service = installer.target(CalendarSymbolResolver.FORCE_ALERT_SERVICE);
            showUi = installer.method(service, symbols.showUiMethod(), int.class, false,
                    Intent.class, int.class, int.class);
        } else {
            Class<?> dataBean = installer.target(symbols.dataBeanClass());
            Class<?> fluidCheck = installer.target(symbols.fluidCheckInterface());
            showUi = installer.staticMethod(controller, symbols.showUiMethod(), boolean.class,
                    Context.class, dataBean, fluidCheck, listener);
        }
        Method stopRing = installer.staticMethod(controller, symbols.stopRingMethod(), void.class, boolean.class);
        this.stopRingMethod = stopRing;
        Method lockOnCreate = lockScreen.getDeclaredMethod("onCreate", Bundle.class);
        Method lockOnDestroy = lockScreen.getDeclaredMethod("onDestroy");

        boolean localControl = actionsResolved();
        if (!localControl) ProbeLog.info("REMINDER_CALENDAR_ACTIONS_UNAVAILABLE");
        daily = new CalendarDailyAlarms(app, ownerUid, settings, localControl, symbols.source(), worker, this);

        if (extended) {
            boolean hookedEarly = false;
            if (early != null && early.matches(showUi, null)) {
                early.attach((key, event) -> {
                    if (closed.get()) return;
                    try {
                        if (key != null && key.startsWith("service:")) {
                            if (event != null && event.args().length > 0) {
                                shownFromInfo(event.args()[0], event.at(), event.elapsed());
                            }
                        } else if ("lock".equals(key)) {
                            activeLockScreen = new WeakReference<>(
                                    event != null && event.owner() instanceof Activity a ? a : null);
                        }
                    } catch (RuntimeException | LinkageError error) {
                        ProbeLog.failure("CALENDAR_EARLY_EVENT_FAILED", error);
                    }
                });
                hookedEarly = true;
            } else if (early != null) {
                early.close();
            }
            if (!hookedEarly) {
                installer.observe("calendar.force.show", showUi, (chain, result) -> {
                    if (closed.get()) return;
                    try {
                        Object arg0 = chain.getArg(0);
                        if (!(arg0 instanceof Intent intent)) return;
                        Object info = intent.getSerializableExtra("notification_info");
                        if (info != null) {
                            shownFromInfo(info, System.currentTimeMillis(), SystemClock.elapsedRealtime());
                        }
                    } catch (RuntimeException | LinkageError error) {
                        ProbeLog.failure("CALENDAR_SHOW_FAILED", error);
                    }
                });
            }
            installer.observe("calendar.force.stop", stopRing, (chain, result) -> {
                if (Boolean.FALSE.equals(chain.getArg(0))) stopped();
            });
            installer.observe("calendar.lock.create", lockOnCreate, (chain, result) -> {
                if (chain.getThisObject() instanceof Activity activity) {
                    activeLockScreen = new WeakReference<>(activity);
                }
            });
            installer.observe("calendar.lock.destroy", lockOnDestroy, (chain, result) -> {
                if (chain.getThisObject() instanceof Activity activity && activeLockScreen.get() == activity) {
                    activeLockScreen = new WeakReference<>(null);
                }
            });
            return;
        }

        if (early != null && early.matches(showUi, stopRing)) {
            early.attach((key, event) -> {
                if (closed.get()) return;
                if ("ring".equals(key)) {
                    if (event == null) stopped();
                    else shown(event.args()[1], event.args()[3], event.at(), event.elapsed());
                } else if ("lock".equals(key)) {
                    activeLockScreen = new WeakReference<>(event != null && event.owner() instanceof Activity a ? a : null);
                }
            });
            return;
        }
        if (early != null) early.close();
        installer.observe("calendar.force.show", showUi, (chain, result) -> {
            if (Boolean.TRUE.equals(result)) shown(chain.getArg(1), chain.getArg(3),
                    System.currentTimeMillis(), SystemClock.elapsedRealtime());
        });
        installer.observe("calendar.force.stop", stopRing, (chain, result) -> {
            if (Boolean.FALSE.equals(chain.getArg(0))) stopped();
        });

        installer.observe("calendar.lock.create", lockOnCreate, (chain, result) -> {
            if (chain.getThisObject() instanceof Activity activity) {
                activeLockScreen = new WeakReference<>(activity);
            }
        });

        installer.observe("calendar.lock.destroy", lockOnDestroy, (chain, result) -> {
            if (chain.getThisObject() instanceof Activity activity && activeLockScreen.get() == activity) {
                activeLockScreen = new WeakReference<>(null);
            }
        });
    }

    private boolean isActiveForceAlert(Object info) {
        if (info == null) return false;
        try {
            if (serviceShowingField == null || serviceRecordsField == null || recordInfoField == null) return false;
            if (!serviceShowingField.getBoolean(null)) return false;
            Object raw = serviceRecordsField.get(null);
            if (!(raw instanceof LongSparseArray<?> records) || records.size() != 1) return false;
            Object record = records.valueAt(0);
            if (record == null || !recordInfoField.getDeclaringClass().isInstance(record)) return false;
            if (recordInfoField.get(record) != info) return false;
            if (isForceAlertMethod == null) return false;
            Object result = isForceAlertMethod.invoke(info);
            return Boolean.TRUE.equals(result);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            return false;
        }
    }

    private void shownFromInfo(Object info, long wall, long elapsed) {
        if (info == null || closed.get() || !isActiveForceAlert(info)) return;
        String title = "";
        long targetId = 0L;
        try {
            Object value = titleGetter.invoke(info);
            if (value instanceof String text) title = text;
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        try {
            Object value = targetIdGetter.invoke(info);
            if (value instanceof Long id) targetId = id;
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        boolean isTodo = TASK_NOTIFICATION_INFO_CLASS.equals(info.getClass().getName());
        if (isTodo && title.trim().isEmpty()) title = TODO_FALLBACK_TITLE;
        CalendarActionTarget old = liveTarget;
        if (old != null && old.sameNativeInfo(info)) return;

        Object bean = null, listener = null;
        UiBinding binding = findUiBinding(info);
        if (binding != null) {
            bean = binding.bean;
            listener = binding.listener;
        }
        CalendarActionTarget.Occurrence occurrence = null;
        try { occurrence = CalendarActionTarget.Occurrence.read(info); }
        catch (ReflectiveOperationException | RuntimeException ignored) {}
        if (occurrence != null && occurrence.id() != targetId) occurrence = null;
        CalendarActionTarget target = new CalendarActionTarget(bean, listener, info, occurrence);
        liveTarget = target;
        String kind = isTodo ? "TODO" : "EVENT";
        String key = kind + ":" + targetId + "@" + (wall / 5_000L);
        ProbeLog.info("CALENDAR_FORCE_SHOW kind=" + kind);
        CalendarDailyAlarms d = daily;
        if (d != null) d.onRingStart(target, key, title, wall, elapsed);
    }

    private record UiBinding(Object bean, Object listener) {}

    private UiBinding findUiBinding(Object info) {
        try {
            UiBinding lockBinding = bindingFromFields(lockScreenClass, null, true);
            UiBinding topBinding = null;
            if (topWindowInstanceField != null) {
                Object top = topWindowInstanceField.get(null);
                if (top != null) {
                    topBinding = bindingFromFields(top.getClass(), top, false);
                }
            }
            boolean lockMatch = lockBinding != null && bindingInfo(lockBinding.listener) == info;
            boolean topMatch = topBinding != null && bindingInfo(topBinding.listener) == info;
            if (lockMatch == topMatch) return null;
            return lockMatch ? lockBinding : topBinding;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            return null;
        }
    }

    private Object bindingInfo(Object listener) {
        return notificationInfo(listener);
    }

    private UiBinding bindingFromFields(Class<?> type, Object owner, boolean staticFields)
            throws IllegalAccessException {
        Object bean = null, listener = null;
        boolean foundBean = false, foundListener = false;
        for (Class<?> current = type; current != null && current.getClassLoader() == type.getClassLoader();
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) != staticFields) continue;
                if (listenerInterface.isAssignableFrom(field.getType())) {
                    if (foundListener) return null;
                    field.setAccessible(true);
                    listener = field.get(owner);
                    foundListener = true;
                } else if (dataBeanClass.isAssignableFrom(field.getType())) {
                    if (foundBean) return null;
                    field.setAccessible(true);
                    bean = field.get(owner);
                    foundBean = true;
                }
            }
        }
        return foundBean && foundListener && bean != null && listener != null
                ? new UiBinding(bean, listener) : null;
    }

    private void shown(Object bean, Object listenerObj, long wall, long elapsed) {
        if (bean == null) return;
        String title = null;
        long targetId = 0L;
        try { title = (String) titleGetter.invoke(bean); } catch (Exception ignored) {}
        try {
            Object rawId = targetIdGetter.invoke(bean);
            if (rawId instanceof Long l) targetId = l;
        } catch (Exception ignored) {}
        Object info = notificationInfo(listenerObj);
        boolean isTodo = info != null && TASK_NOTIFICATION_INFO_CLASS.equals(info.getClass().getName());
        if (isTodo && (title == null || title.trim().isEmpty())) {
            title = TODO_FALLBACK_TITLE;
        }
        CalendarActionTarget old = liveTarget;
        if (old != null && old.sameArguments(bean, listenerObj)) return;
        CalendarActionTarget.Occurrence occurrence = null;
        try { occurrence = CalendarActionTarget.Occurrence.read(info); }
        catch (ReflectiveOperationException | RuntimeException ignored) { /* Other native surfaces remain usable. */ }
        if (occurrence != null && occurrence.id() != targetId) occurrence = null;
        CalendarActionTarget target = new CalendarActionTarget(bean, listenerObj, occurrence);
        liveTarget = target;
        String kind = isTodo ? "TODO" : "EVENT";
        String key = kind + ":" + targetId + "@" + (wall / 5_000L);
        ProbeLog.info("CALENDAR_FORCE_SHOW kind=" + kind);
        CalendarDailyAlarms d = daily;
        if (d != null) d.onRingStart(target, key, title, wall, elapsed);
    }

    private void stopped() {
        CalendarActionTarget ended = liveTarget;
        liveTarget = null;
        String run = pendingRun;
        String action = pendingAction;
        if (pendingTarget == ended && run != null && action != null) {
            pendingTarget = null;
            pendingRun = null;
            pendingAction = null;
            ProbeLog.info("CALENDAR_ACTION_TERMINAL operation=" + action + " result=VERIFIED");
            CalendarDailyAlarms d = daily;
            if (d != null) d.actionResult(run, action, "VERIFIED");
        }
        CalendarDailyAlarms d = daily;
        if (d != null) d.onRingEnd(ended);
    }

    boolean hasActiveRing() {
        CalendarDailyAlarms d = daily;
        return d != null && d.hasActiveRing();
    }

    @Override
    public boolean isLive(CalendarActionTarget target) {
        return target != null && liveTarget == target;
    }

    @Override
    public void watchAction(CalendarActionTarget target, String run, int id, String action, long at, long elapsed) {
        if (closed.get() || !actionsResolved()) {
            reportAction(run, action, "REJECTED");
            return;
        }
        boolean snooze = "SNOOZE".equals(action);
        if (!snooze && !"DISMISS".equals(action)) {
            reportAction(run, action, "REJECTED");
            return;
        }
        main.post(() -> {
            CalendarDailyAlarms alarms = daily;
            if (closed.get() || !isLive(target) || alarms == null || !alarms.allowsAction(target, run, id, at, elapsed)) {
                reportAction(run, action, "REJECTED");
                return;
            }
            pendingTarget = target;
            pendingRun = run;
            pendingAction = action;
            String uiMode = dispatchOnMain(target, snooze);
            if (uiMode == null) {
                if (run.equals(pendingRun)) {
                    pendingTarget = null;
                    pendingRun = null;
                    pendingAction = null;
                }
                ProbeLog.info("CALENDAR_LIVE_ACTION operation=" + action + " result=REJECTED");
                reportAction(run, action, "REJECTED");
                return;
            }
            ProbeLog.info("CALENDAR_LIVE_ACTION operation=" + action + " ui_mode=" + uiMode + " result=APPLIED");
            // If stopRing(false) already ran synchronously during dispatchOnMain, pendingRun is already cleared.
            if (run.equals(pendingRun)) {
                reportAction(run, action, "APPLIED");
                main.postDelayed(() -> {
                    if (run.equals(pendingRun)) {
                        pendingTarget = null;
                        pendingRun = null;
                        pendingAction = null;
                        ProbeLog.info("CALENDAR_ACTION_TERMINAL operation=" + action + " result=UNCERTAIN");
                        reportAction(run, action, "UNCERTAIN");
                    }
                }, VERIFY_TIMEOUT_MS);
            }
        });
    }

    private String dispatchOnMain(CalendarActionTarget target, boolean snooze) {
        try {
            List<?> cards = activeFluidCards();
            Object card = target.matchingCard(cards, this::cardOccurrence);
            if (card != null && isLive(target)) {
                if (snooze) {
                    card.getClass().getMethod("laterReminder").invoke(card);
                    if (!isLive(target) || target.matchingCard(activeFluidCards(), this::cardOccurrence) != card)
                        return "FLUID_CARD";
                }
                card.getClass().getMethod("closeFluidCard").invoke(card);
                List<?> remaining = activeFluidCards();
                if (isLive(target) && remaining != null
                        && remaining.stream().allMatch(other -> other == card)) stopFluidRingtoneQuietly();
                return "FLUID_CARD";
            }
            // Never use the global ringtone or an unrelated visible card as a fallback.
            if (cards != null && !cards.isEmpty()) return null;
            Activity lock = activeLockScreen.get();
            boolean lockShowing = lock != null && !lock.isFinishing() && !lock.isDestroyed();
            Class<?> listenerType = listenerInterface;
            Class<?> beanType = dataBeanClass;
            if (lockShowing && target.ownsUi(lock, listenerType, beanType, true) && isLive(target)) {
                (snooze ? lockScreenSnoozeMethod : lockScreenDismissMethod).invoke(lock);
                return "LOCK_SCREEN";
            }
            Object top = topWindowInstanceField.get(null);
            boolean topShowing = top != null && topWindowShowingField.getBoolean(null);
            if (topShowing && target.ownsUi(top, listenerType, beanType, false) && isLive(target)) {
                (snooze ? topWindowSnoozeMethod : topWindowDismissMethod).invoke(top);
                return "TOP_WINDOW";
            }
            if (lockShowing || topShowing || !isLive(target)) return null;
            Object listener = target.listener();
            if (listener != null) {
                (snooze ? listenerSnoozeMethod : listenerDismissMethod).invoke(listener);
                if (cards != null && isLive(target)) stopRingQuietly();
                return "LISTENER";
            }
        } catch (Exception | LinkageError failed) {
            // A native method can have applied a mutation before throwing. Never try a second target.
            ProbeLog.failure("CALENDAR_HOST_CONTROL_FAILED", failed);
        }
        return null;
    }

    private CalendarActionTarget.Occurrence cardOccurrence(Object card) throws ReflectiveOperationException {
        // Same model lookup as ForceReminderCard.laterReminder() on ColorOS Calendar 17.6.30.
        if (card == null || fluidManagerInstance == null) return null;
        Object seed = card.getClass().getMethod("getNowCard").invoke(card);
        if (seed == null) return null;
        String id = (String) seed.getClass().getMethod("getServiceInstanceId").invoke(seed);
        if (id == null || id.isEmpty()) return null;
        Object model = fluidManagerInstance.getClass().getMethod("getFluidSeedingModel", String.class)
                .invoke(fluidManagerInstance, id);
        if (model == null) return null;
        Object info = model.getClass().getMethod("toNotificationInfo").invoke(model);
        return CalendarActionTarget.Occurrence.read(info);
    }

    private List<?> activeFluidCards() {
        if (fluidManagerInstance == null || fluidGetForceCards == null) return null;
        try {
            Object raw = fluidGetForceCards.invoke(fluidManagerInstance);
            return raw instanceof List<?> list ? new java.util.ArrayList<>(list) : null;
        } catch (Exception | LinkageError ignored) {
            return null;
        }
    }

    private void stopRingQuietly() {
        if (stopRingNoArgMethod != null) {
            try { stopRingNoArgMethod.invoke(null); return; } catch (Exception | LinkageError ignored) {}
        }
        Method stop = stopRingMethod;
        if (stop != null) {
            try { stop.invoke(null, false); } catch (Exception | LinkageError ignored) {}
        }
    }

    private void stopFluidRingtoneQuietly() {
        if (fluidRingtoneInstance != null && fluidStopRingtone != null) {
            try {
                fluidStopRingtone.invoke(fluidRingtoneInstance);
                return;
            } catch (Exception | LinkageError ignored) {}
        }
        stopRingQuietly();
    }

    private void reportAction(String run, String action, String status) {
        CalendarDailyAlarms d = daily;
        if (d != null) d.actionResult(run, action, status);
    }

    /**
     * Structurally inspects the unobfuscated INotificationInfo field on ForceAlertService's listener
     * to distinguish ColorOS Calendar To-Do strong reminders (TaskNotificationInfo) from events so
     * their independent database IDs can never collide in ring deduplication.
     */
    private static Object notificationInfo(Object listenerObj) {
        if (listenerObj == null) return null;
        try {
            for (Field field : listenerObj.getClass().getDeclaredFields()) {
                Class<?> fieldType = field.getType();
                if (NOTIFICATION_INFO_INTERFACE.equals(fieldType.getName())
                        || TASK_NOTIFICATION_INFO_CLASS.equals(fieldType.getName())) {
                    field.setAccessible(true);
                    Object info = field.get(listenerObj);
                    if (info != null) return info;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        return null;
    }

    void close() {
        if (!closed.compareAndSet(false, true)) return;
        liveTarget = null;
        pendingTarget = null;
        pendingRun = null;
        pendingAction = null;
        activeLockScreen = new WeakReference<>(null);
        CalendarDailyAlarms d = daily;
        daily = null;
        if (d != null) d.close();
        // Let the final END queued by daily.close() reach Health.
        worker.shutdown();
    }
}
