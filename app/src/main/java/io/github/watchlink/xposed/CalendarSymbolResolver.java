package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resolves obfuscated ColorOS Calendar strong-reminder (ForceAlert) symbols structurally from
 * unobfuscated anchor classes (OPlusCalendarApplication, ForceAlertService, ForceAlertLockScreen)
 * while verifying lockscreen, floating top-window, and listener dismiss/snooze action contracts.
 */
final class CalendarSymbolResolver {
    static final String SCHEMA = "calendar-v2";
    static final String APPLICATION = "com.coloros.calendar.app.app.OPlusCalendarApplication";
    static final String FORCE_ALERT_SERVICE = "com.android.calendar.alerts.ForceAlertService";
    static final String LOCK_SCREEN = "com.coloros.calendar.business.forcealertbiz.component.ForceAlertLockScreen";
    static final String FLUID_MANAGER = "com.android.calendar.seedling.notificationfluidcard.FluidSeedingManager";
    static final String FLUID_RINGTONE = "com.android.calendar.seedling.notificationfluidcard.RingtoneAndVibrateManager";

    private static final String D_APPLICATION = desc(APPLICATION);
    private static final String D_FORCE_ALERT_SERVICE = desc(FORCE_ALERT_SERVICE);
    private static final String D_LOCK_SCREEN = desc(LOCK_SCREEN);
    private static final String D_NOTIFICATION_INFO = "Lcom/android/calendar/alerts/INotificationInfo;";
    private static final String D_CONTEXT = "Landroid/content/Context;";
    private static final String D_APP = "Landroid/app/Application;";
    private static final String D_STRING = "Ljava/lang/String;";
    private static final String D_URI = "Landroid/net/Uri;";
    private static final Pattern DEX = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");

    record Symbols(
            String applicationGetter,
            String controllerClass,
            String showUiMethod,
            String stopRingMethod,
            String stopRingNoArgMethod,
            String dataBeanClass,
            String titleGetter,
            String targetIdGetter,
            String fluidCheckInterface,
            String listenerInterface,
            String listenerDismissMethod,
            String listenerSnoozeMethod,
            String lockScreenDismissMethod,
            String lockScreenSnoozeMethod,
            String topWindowClass,
            String topWindowInstanceField,
            String topWindowShowingField,
            String topWindowDismissMethod,
            String topWindowSnoozeMethod,
            boolean actionContractVerified,
            String serviceRecords,
            String recordInfo,
            String recordClass,
            String serviceShowing,
            String source) {

        /** Compatibility constructor for the legacy 17.6.x layout. */
        Symbols(String applicationGetter, String controllerClass, String showUiMethod,
                String stopRingMethod, String stopRingNoArgMethod, String dataBeanClass,
                String titleGetter, String targetIdGetter, String fluidCheckInterface,
                String listenerInterface, String listenerDismissMethod, String listenerSnoozeMethod,
                String lockScreenDismissMethod, String lockScreenSnoozeMethod, String topWindowClass,
                String topWindowInstanceField, String topWindowShowingField,
                String topWindowDismissMethod, String topWindowSnoozeMethod,
                boolean actionContractVerified, String source) {
            this(applicationGetter, controllerClass, showUiMethod, stopRingMethod, stopRingNoArgMethod,
                    dataBeanClass, titleGetter, targetIdGetter, fluidCheckInterface, listenerInterface,
                    listenerDismissMethod, listenerSnoozeMethod, lockScreenDismissMethod, lockScreenSnoozeMethod,
                    topWindowClass, topWindowInstanceField, topWindowShowingField, topWindowDismissMethod,
                    topWindowSnoozeMethod, actionContractVerified, "", "", "", "", source);
        }

        /** Calendar 17.9+ exposes the active alert through a static service record map. */
        boolean extended() {
            return !empty(serviceRecords) && !empty(recordInfo)
                    && !empty(recordClass) && !empty(serviceShowing);
        }

        Map<String, String> toMap() {
            Map<String, String> map = new HashMap<>();
            map.put("applicationGetter", str(applicationGetter));
            map.put("controllerClass", str(controllerClass));
            map.put("showUiMethod", str(showUiMethod));
            map.put("stopRingMethod", str(stopRingMethod));
            map.put("stopRingNoArgMethod", str(stopRingNoArgMethod));
            map.put("dataBeanClass", str(dataBeanClass));
            map.put("titleGetter", str(titleGetter));
            map.put("targetIdGetter", str(targetIdGetter));
            map.put("fluidCheckInterface", str(fluidCheckInterface));
            map.put("listenerInterface", str(listenerInterface));
            map.put("listenerDismissMethod", str(listenerDismissMethod));
            map.put("listenerSnoozeMethod", str(listenerSnoozeMethod));
            map.put("lockScreenDismissMethod", str(lockScreenDismissMethod));
            map.put("lockScreenSnoozeMethod", str(lockScreenSnoozeMethod));
            map.put("topWindowClass", str(topWindowClass));
            map.put("topWindowInstanceField", str(topWindowInstanceField));
            map.put("topWindowShowingField", str(topWindowShowingField));
            map.put("topWindowDismissMethod", str(topWindowDismissMethod));
            map.put("topWindowSnoozeMethod", str(topWindowSnoozeMethod));
            map.put("actionContractVerified", Boolean.toString(actionContractVerified));
            map.put("serviceRecords", str(serviceRecords));
            map.put("recordInfo", str(recordInfo));
            map.put("recordClass", str(recordClass));
            map.put("serviceShowing", str(serviceShowing));
            return map;
        }

        static Symbols fromCache(Map<String, String> map) {
            if (map == null || map.isEmpty()) return null;
            String appGet = map.getOrDefault("applicationGetter", "");
            String controller = req(map, "controllerClass");
            String showUi = req(map, "showUiMethod");
            String stopRing = req(map, "stopRingMethod");
            String dataBean = req(map, "dataBeanClass");
            String titleGet = req(map, "titleGetter");
            String targetIdGet = req(map, "targetIdGetter");
            String fluidCheck = map.getOrDefault("fluidCheckInterface", "");
            String listener = req(map, "listenerInterface");
            String serviceRecords = map.getOrDefault("serviceRecords", "");
            String recordInfo = map.getOrDefault("recordInfo", "");
            String recordClass = map.getOrDefault("recordClass", "");
            String serviceShowing = map.getOrDefault("serviceShowing", "");
            boolean extended = !empty(serviceRecords) && !empty(recordInfo)
                    && !empty(recordClass) && !empty(serviceShowing);
            if (!extended && (empty(appGet) || empty(fluidCheck))) {
                return null;
            }
            if (controller == null || showUi == null || stopRing == null
                    || dataBean == null || titleGet == null || targetIdGet == null
                    || listener == null) {
                return null;
            }
            String stopNoArg = map.getOrDefault("stopRingNoArgMethod", "");
            String lDismiss = map.getOrDefault("listenerDismissMethod", "");
            String lSnooze = map.getOrDefault("listenerSnoozeMethod", "");
            String lockDismiss = map.getOrDefault("lockScreenDismissMethod", "");
            String lockSnooze = map.getOrDefault("lockScreenSnoozeMethod", "");
            String topClass = map.getOrDefault("topWindowClass", "");
            String topInst = map.getOrDefault("topWindowInstanceField", "");
            String topShow = map.getOrDefault("topWindowShowingField", "");
            String topDismiss = map.getOrDefault("topWindowDismissMethod", "");
            String topSnooze = map.getOrDefault("topWindowSnoozeMethod", "");
            boolean verified = "true".equals(map.get("actionContractVerified"))
                    && !lDismiss.isEmpty() && !lSnooze.isEmpty()
                    && !lockDismiss.isEmpty() && !lockSnooze.isEmpty()
                    && !topClass.isEmpty() && !topInst.isEmpty() && !topShow.isEmpty()
                    && !topDismiss.isEmpty() && !topSnooze.isEmpty();
            if (!extended) verified = verified && !stopNoArg.isEmpty();
            return new Symbols(appGet, controller, showUi, stopRing,
                    verified ? stopNoArg : "",
                    dataBean, titleGet, targetIdGet, fluidCheck, listener,
                    verified ? lDismiss : "", verified ? lSnooze : "",
                    verified ? lockDismiss : "", verified ? lockSnooze : "",
                    verified ? topClass : "", verified ? topInst : "", verified ? topShow : "",
                    verified ? topDismiss : "", verified ? topSnooze : "",
                    verified, serviceRecords, recordInfo, recordClass, serviceShowing, "CACHE");
        }

        private static String req(Map<String, String> map, String key) {
            String value = map.get(key);
            return value == null || value.isEmpty() ? null : value;
        }

        private static boolean empty(String value) {
            return value == null || value.isEmpty();
        }

        private static String str(String value) {
            return value == null ? "" : value;
        }
    }

    static Symbols resolve(ApkSymbolCache cache, String... sources) {
        String fp = cache == null ? null : ApkSymbolCache.fingerprint(SCHEMA, sources);
        if (cache != null) {
            Symbols cached = Symbols.fromCache(cache.read(fp));
            if (cached != null) return cached;
        }
        Symbols scanned = scanApk(sources);
        if (scanned != null && cache != null) {
            cache.write(fp, scanned.toMap());
        }
        return scanned;
    }

    static Symbols scanApk(String... sources) {
        if (sources == null || sources.length == 0) return null;
        Symbols extended = scanExtended(sources);
        if (extended != null) return extended;
        try {
            ClassDef application = null, service = null, lockScreen = null;
            List<DexBackedDexFile> dexes = new ArrayList<>();
            for (String source : sources) {
                if (source == null) continue;
                try (ZipFile archive = new ZipFile(source)) {
                    Enumeration<? extends ZipEntry> entries = archive.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        if (!DEX.matcher(entry.getName()).matches()) continue;
                        try (BufferedInputStream in = new BufferedInputStream(archive.getInputStream(entry))) {
                            DexBackedDexFile dex = DexBackedDexFile.fromInputStream(null, in);
                            boolean keep = false;
                            for (ClassDef type : dex.getClasses()) {
                                String d = type.getType();
                                if (D_APPLICATION.equals(d)) { application = type; keep = true; }
                                else if (D_FORCE_ALERT_SERVICE.equals(d)) { service = type; keep = true; }
                                else if (D_LOCK_SCREEN.equals(d)) { lockScreen = type; keep = true; }
                            }
                            if (keep) dexes.add(dex);
                        }
                    }
                }
            }
            if (application == null || service == null || lockScreen == null) return null;

            String appGetter = findApplicationGetter(application);
            if (appGetter == null) return null;

            // 1. ForceAlertService -> controllerClass.showUiMethod(Context, dataBean, fluidCheck, listener)Z
            MethodReference showCall = findShowForceAlertCall(service);
            if (showCall == null) return null;
            String controllerDesc = showCall.getDefiningClass();
            String showUiMethod = showCall.getName();
            String dataBeanDesc = showCall.getParameterTypes().get(1).toString();
            String fluidCheckDesc = showCall.getParameterTypes().get(2).toString();
            String listenerDesc = showCall.getParameterTypes().get(3).toString();

            ClassDef controllerDef = findClass(dexes, sources, controllerDesc);
            ClassDef dataBeanDef = findClass(dexes, sources, dataBeanDesc);
            if (controllerDef == null || dataBeanDef == null) return null;

            // 2. Verify showUiMethod body on controller & find stopRingMethod(Z)V, stopRingNoArgMethod()V, topWindowClass
            Method showMethodDef = findDirectMethod(controllerDef, showUiMethod,
                    List.of(D_CONTEXT, dataBeanDesc, fluidCheckDesc, listenerDesc), "Z");
            if (showMethodDef == null || !verifyShowUiMethod(showMethodDef)) return null;

            String stopRingMethod = findStopRingMethod(controllerDef);
            if (stopRingMethod == null) return null;
            String stopRingNoArgMethod = findStopRingNoArgMethod(controllerDef, stopRingMethod);

            // 3. DataBean titleGetter()String and targetIdGetter()J from 4-arg constructor (String, String, Uri, long)V
            DataBeanGetters beanGetters = findDataBeanGetters(dataBeanDef);
            if (beanGetters == null) return null;

            // 4. Verify LockScreen stop/snooze + listener dismiss/snooze + TopWindow dismiss/snooze contracts
            String topWindowDesc = findTopWindowClass(showMethodDef, dataBeanDesc, listenerDesc);
            LockActions lockActions = stopRingNoArgMethod == null ? null
                    : findLockScreenActions(lockScreen, controllerDesc, stopRingNoArgMethod, listenerDesc);

            String listenerDismiss = "", listenerSnooze = "";
            String lockDismiss = "", lockSnooze = "";
            String topClass = "", topInst = "", topShow = "", topDismiss = "", topSnooze = "";
            boolean contractVerified = false;

            if (lockActions != null && topWindowDesc != null) {
                ClassDef topWindowDef = findClass(dexes, sources, topWindowDesc);
                if (topWindowDef != null) {
                    TopWindowContract top = findTopWindowContract(
                            topWindowDef, listenerDesc, lockActions.listenerDismiss, lockActions.listenerSnooze);
                    if (top != null) {
                        listenerDismiss = lockActions.listenerDismiss;
                        listenerSnooze = lockActions.listenerSnooze;
                        lockDismiss = lockActions.lockDismiss;
                        lockSnooze = lockActions.lockSnooze;
                        topClass = toClassName(topWindowDesc);
                        topInst = top.instanceField;
                        topShow = top.showingField;
                        topDismiss = top.dismissMethod;
                        topSnooze = top.snoozeMethod;
                        contractVerified = true;
                    }
                }
            }

            return new Symbols(
                    appGetter,
                    toClassName(controllerDesc),
                    showUiMethod,
                    stopRingMethod,
                    contractVerified ? stopRingNoArgMethod : "",
                    toClassName(dataBeanDesc),
                    beanGetters.titleGetter,
                    beanGetters.targetIdGetter,
                    toClassName(fluidCheckDesc),
                    toClassName(listenerDesc),
                    listenerDismiss,
                    listenerSnooze,
                    lockDismiss,
                    lockSnooze,
                    topClass,
                    topInst,
                    topShow,
                    topDismiss,
                    topSnooze,
                    contractVerified,
                    "DEX_SCAN");
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            return null;
        }
    }

    private static final String D_SERVICE = desc(FORCE_ALERT_SERVICE);
    private static final String D_LOCK_SPARSE = "Landroid/util/LongSparseArray;";
    private static final String D_BOOLEAN = "Z";
    private static final String D_LONG = "J";

    /**
     * ColorOS Calendar 17.9+ moved the strong-reminder launch into ForceAlertService.onStartCommand
     * and stores the active alert in a static LongSparseArray of record objects. Resolve that
     * layout without assuming any obfuscated short names.
     */
    private static Symbols scanExtended(String... sources) {
        if (sources == null || sources.length == 0) return null;
        try {
            List<DexBackedDexFile> dexes = new ArrayList<>();
            Map<String, ClassDef> classes = new HashMap<>();
            Set<String> duplicates = new HashSet<>();
            for (String source : sources) {
                if (source == null) continue;
                try (ZipFile archive = new ZipFile(source)) {
                    Enumeration<? extends ZipEntry> entries = archive.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        if (!DEX.matcher(entry.getName()).matches()) continue;
                        try (BufferedInputStream in = new BufferedInputStream(archive.getInputStream(entry))) {
                            DexBackedDexFile dex = DexBackedDexFile.fromInputStream(null, in);
                            dexes.add(dex);
                            for (ClassDef type : dex.getClasses()) {
                                if (classes.put(type.getType(), type) != null) duplicates.add(type.getType());
                            }
                        }
                    }
                }
            }
            if (classes.isEmpty() || duplicates.contains(D_SERVICE) || duplicates.contains(D_LOCK_SCREEN)) {
                return null;
            }
            ClassDef service = classes.get(D_SERVICE);
            ClassDef lockScreen = classes.get(D_LOCK_SCREEN);
            ClassDef notificationInfo = classes.get(D_NOTIFICATION_INFO);
            if (service == null || lockScreen == null || notificationInfo == null) return null;
            Method onStart = findAnyMethod(service, "onStartCommand",
                    List.of("Landroid/content/Intent;", "I", "I"), "I");
            if (onStart == null || onStart.getImplementation() == null
                    || !containsString(onStart, "showForceAlertUI")) {
                return null;
            }
            MethodReference launch = findLockScreenLaunch(onStart);
            if (launch == null) return null;
            String dataBeanDesc = launch.getParameterTypes().get(1).toString();
            String listenerDesc = launch.getParameterTypes().get(2).toString();
            if (classes.get(dataBeanDesc) == null || classes.get(listenerDesc) == null) return null;

            String titleGetter = requireNoArgMethod(notificationInfo, "getTitle", D_STRING);
            String targetIdGetter = requireNoArgMethod(notificationInfo, "getTargetId", D_LONG);
            if (titleGetter == null || targetIdGetter == null) return null;

            String controllerDesc = null, stopRingMethod = null;
            for (ClassDef type : classes.values()) {
                for (Method method : type.getDirectMethods()) {
                    if (!isStopRingMethod(method)) continue;
                    if (controllerDesc != null
                            && (!controllerDesc.equals(type.getType()) || !stopRingMethod.equals(method.getName()))) {
                        return null;
                    }
                    controllerDesc = type.getType();
                    stopRingMethod = method.getName();
                }
            }
            if (controllerDesc == null) return null;
            ClassDef controller = classes.get(controllerDesc);

            String serviceShowing = null;
            String recordClassDesc = null, recordInfo = null;
            for (Instruction insn : onStart.getImplementation().getInstructions()) {
                if (!(insn instanceof ReferenceInstruction ref)
                        || !(ref.getReference() instanceof FieldReference field)) continue;
                if (controllerDesc.equals(field.getDefiningClass()) && D_BOOLEAN.equals(field.getType())) {
                    if (serviceShowing != null && !serviceShowing.equals(field.getName())) return null;
                    serviceShowing = field.getName();
                }
                if (D_NOTIFICATION_INFO.equals(field.getType())
                        && !D_NOTIFICATION_INFO.equals(field.getDefiningClass())) {
                    if (recordClassDesc != null && (!recordClassDesc.equals(field.getDefiningClass())
                            || !recordInfo.equals(field.getName()))) return null;
                    recordClassDesc = field.getDefiningClass();
                    recordInfo = field.getName();
                }
            }
            if (serviceShowing == null || !hasStaticField(controller, serviceShowing, D_BOOLEAN)) return null;

            String serviceRecords = null;
            for (Field field : service.getStaticFields()) {
                if (!D_LOCK_SPARSE.equals(field.getType())) continue;
                if (serviceRecords != null) return null;
                serviceRecords = field.getName();
            }
            if (serviceRecords == null || recordClassDesc == null || recordInfo == null) return null;
            ClassDef recordClass = classes.get(recordClassDesc);
            if (recordClass == null || !hasInstanceField(recordClass, recordInfo, D_NOTIFICATION_INFO)) {
                return null;
            }

            LockActions lockActions = findLockScreenActionsV2(
                    lockScreen, controllerDesc, stopRingMethod, listenerDesc);
            if (lockActions == null) return null;
            ExtendedTopWindow top = findTopWindowContractV2(classes, listenerDesc,
                    lockActions.listenerDismiss, lockActions.listenerSnooze);
            if (top == null) return null;

            return new Symbols(
                    "",
                    toClassName(controllerDesc),
                    onStart.getName(),
                    stopRingMethod,
                    "",
                    toClassName(dataBeanDesc),
                    titleGetter,
                    targetIdGetter,
                    "",
                    toClassName(listenerDesc),
                    lockActions.listenerDismiss,
                    lockActions.listenerSnooze,
                    lockActions.lockDismiss,
                    lockActions.lockSnooze,
                    toClassName(top.windowDesc),
                    top.contract.instanceField,
                    top.contract.showingField,
                    top.contract.dismissMethod,
                    top.contract.snoozeMethod,
                    true,
                    serviceRecords,
                    recordInfo,
                    toClassName(recordClassDesc),
                    serviceShowing,
                    "DEX_SCAN");
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            return null;
        }
    }

    private static Method findAnyMethod(ClassDef owner, String name, List<String> params, String returnType) {
        for (Method m : owner.getDirectMethods()) {
            if (matchesMethod(m, name, params, returnType)) return m;
        }
        for (Method m : owner.getVirtualMethods()) {
            if (matchesMethod(m, name, params, returnType)) return m;
        }
        return null;
    }

    private static boolean matchesMethod(Method m, String name, List<String> params, String returnType) {
        if (!name.equals(m.getName()) || !returnType.equals(m.getReturnType())) return false;
        List<? extends CharSequence> actual = m.getParameterTypes();
        if (actual.size() != params.size()) return false;
        for (int i = 0; i < params.size(); i++) {
            if (!params.get(i).contentEquals(actual.get(i))) return false;
        }
        return true;
    }

    private static MethodReference findLockScreenLaunch(Method onStart) {
        MethodReference found = null;
        for (Instruction insn : onStart.getImplementation().getInstructions()) {
            Opcode op = insn.getOpcode();
            if (op != Opcode.INVOKE_STATIC && op != Opcode.INVOKE_STATIC_RANGE) continue;
            if (!(insn instanceof ReferenceInstruction ref)
                    || !(ref.getReference() instanceof MethodReference call)) continue;
            List<? extends CharSequence> params = call.getParameterTypes();
            if (!D_LOCK_SCREEN.equals(call.getDefiningClass()) || params.size() != 4
                    || !"V".equals(call.getReturnType()) || !D_CONTEXT.contentEquals(params.get(0))
                    || !isObjectDesc(params.get(1)) || !isObjectDesc(params.get(2))
                    || !D_LONG.contentEquals(params.get(3))) continue;
            if (found != null && !sameMethod(found, call)) return null;
            found = call;
        }
        return found;
    }

    private static boolean containsString(Method method, String expected) {
        for (Instruction insn : method.getImplementation().getInstructions()) {
            if (insn instanceof ReferenceInstruction ref
                    && ref.getReference() instanceof StringReference text
                    && expected.equals(text.getString())) return true;
        }
        return false;
    }

    private static String requireNoArgMethod(ClassDef type, String name, String returnType) {
        for (Method method : type.getMethods()) {
            if (name.equals(method.getName()) && method.getParameterTypes().isEmpty()
                    && returnType.equals(method.getReturnType())) {
                return name;
            }
        }
        return null;
    }

    private static boolean isStopRingMethod(Method method) {
        int flags = method.getAccessFlags();
        if (!AccessFlags.PUBLIC.isSet(flags) || !AccessFlags.STATIC.isSet(flags)) return false;
        if (method.getImplementation() == null || !"V".equals(method.getReturnType())) return false;
        List<? extends CharSequence> params = method.getParameterTypes();
        if (params.size() != 1 || !D_BOOLEAN.contentEquals(params.get(0))) return false;
        boolean hasLog = false, stopsPlayer = false, cancelsVibrator = false;
        for (Instruction insn : method.getImplementation().getInstructions()) {
            if (!(insn instanceof ReferenceInstruction ref)) continue;
            if (ref.getReference() instanceof StringReference str) {
                if (str.getString().contains("stopRingtoneAndVibrate")) hasLog = true;
            } else if (ref.getReference() instanceof MethodReference call) {
                if ("Landroid/media/MediaPlayer;".equals(call.getDefiningClass())
                        && "stop".equals(call.getName())) stopsPlayer = true;
                else if ("Landroid/os/Vibrator;".equals(call.getDefiningClass())
                        && "cancel".equals(call.getName())) cancelsVibrator = true;
            }
        }
        return hasLog && stopsPlayer && cancelsVibrator;
    }

    private static boolean hasStaticField(ClassDef type, String name, String fieldType) {
        for (Field field : type.getStaticFields()) {
            if (name.equals(field.getName()) && fieldType.equals(field.getType())) return true;
        }
        return false;
    }

    private static boolean hasInstanceField(ClassDef type, String name, String fieldType) {
        for (Field field : type.getInstanceFields()) {
            if (name.equals(field.getName()) && fieldType.equals(field.getType())) return true;
        }
        return false;
    }

    private static LockActions findLockScreenActionsV2(ClassDef lockScreen, String controllerDesc,
                                                       String stopRingMethod, String listenerDesc) {
        String lockDismiss = null, lockSnooze = null;
        String listenerDismiss = null, listenerSnooze = null;
        List<Method> all = new ArrayList<>();
        for (Method m : lockScreen.getDirectMethods()) all.add(m);
        for (Method m : lockScreen.getVirtualMethods()) all.add(m);
        for (Method m : all) {
            int flags = m.getAccessFlags();
            if (AccessFlags.STATIC.isSet(flags) || !m.getParameterTypes().isEmpty()
                    || !"V".equals(m.getReturnType()) || m.getImplementation() == null) continue;
            boolean hasStopLog = false, hasLaterLog = false, callsStopRing = false, callsFinish = false;
            Set<String> listenerCalls = new HashSet<>();
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (!(insn instanceof ReferenceInstruction ref)) continue;
                if (ref.getReference() instanceof StringReference str) {
                    String text = str.getString();
                    if ("execute stopAlert".equals(text)) hasStopLog = true;
                    else if ("execute alertLater".equals(text)) hasLaterLog = true;
                } else if (ref.getReference() instanceof MethodReference call) {
                    if (listenerDesc.equals(call.getDefiningClass())
                            && call.getParameterTypes().isEmpty() && "V".equals(call.getReturnType())) {
                        listenerCalls.add(call.getName());
                    } else if (controllerDesc.equals(call.getDefiningClass())
                            && stopRingMethod.equals(call.getName())
                            && call.getParameterTypes().size() == 1
                            && D_BOOLEAN.contentEquals(call.getParameterTypes().get(0))
                            && "V".equals(call.getReturnType())) {
                        callsStopRing = true;
                    } else if ("Landroid/app/Activity;".equals(call.getDefiningClass())
                            && "finish".equals(call.getName()) && call.getParameterTypes().isEmpty()) {
                        callsFinish = true;
                    }
                }
            }
            if (!callsStopRing || !callsFinish || listenerCalls.size() != 1) continue;
            String listenerMethod = listenerCalls.iterator().next();
            if (hasStopLog && !hasLaterLog) {
                if (lockDismiss != null) return null;
                lockDismiss = m.getName();
                listenerDismiss = listenerMethod;
            } else if (hasLaterLog && !hasStopLog) {
                if (lockSnooze != null) return null;
                lockSnooze = m.getName();
                listenerSnooze = listenerMethod;
            }
        }
        if (lockDismiss == null || lockSnooze == null || listenerDismiss == null || listenerSnooze == null
                || listenerDismiss.equals(listenerSnooze)) {
            return null;
        }
        return new LockActions(lockDismiss, lockSnooze, listenerDismiss, listenerSnooze);
    }

    private record ExtendedTopWindow(String windowDesc, TopWindowContract contract) {}

    private static ExtendedTopWindow findTopWindowContractV2(Map<String, ClassDef> classes,
                                                             String listenerDesc,
                                                             String listenerDismiss,
                                                             String listenerSnooze) {
        ExtendedTopWindow found = null;
        for (ClassDef type : classes.values()) {
            String instanceField = null, showingField = null;
            for (Field field : type.getStaticFields()) {
                if (type.getType().equals(field.getType())) {
                    if (instanceField != null) { instanceField = null; showingField = null; break; }
                    instanceField = field.getName();
                } else if (D_BOOLEAN.equals(field.getType())) {
                    if (showingField != null) { instanceField = null; showingField = null; break; }
                    showingField = field.getName();
                }
            }
            if (instanceField == null || showingField == null) continue;
            String dismissMethod = null, snoozeMethod = null;
            for (Method m : type.getVirtualMethods()) {
                int flags = m.getAccessFlags();
                if (AccessFlags.STATIC.isSet(flags) || !m.getParameterTypes().isEmpty()
                        || !"V".equals(m.getReturnType()) || m.getImplementation() == null) continue;
                Set<String> listenerCalls = new HashSet<>();
                for (Instruction insn : m.getImplementation().getInstructions()) {
                    if (!(insn instanceof ReferenceInstruction ref)
                            || !(ref.getReference() instanceof MethodReference call)) continue;
                    if (call.getParameterTypes().isEmpty() && "V".equals(call.getReturnType())
                            && isListenerCall(classes, call, listenerDesc)) {
                        listenerCalls.add(call.getName());
                    }
                }
                if (listenerCalls.size() != 1) continue;
                String target = listenerCalls.iterator().next();
                if (listenerDismiss.equals(target)) {
                    if (dismissMethod != null) { dismissMethod = null; break; }
                    dismissMethod = m.getName();
                } else if (listenerSnooze.equals(target)) {
                    if (snoozeMethod != null) { snoozeMethod = null; break; }
                    snoozeMethod = m.getName();
                }
            }
            if (dismissMethod == null || snoozeMethod == null || dismissMethod.equals(snoozeMethod)) continue;
            if (found != null) return null;
            found = new ExtendedTopWindow(type.getType(),
                    new TopWindowContract(instanceField, showingField, dismissMethod, snoozeMethod));
        }
        return found;
    }

    private static boolean isListenerCall(Map<String, ClassDef> classes, MethodReference call,
                                          String listenerDesc) {
        if (listenerDesc.equals(call.getDefiningClass())) return true;
        return implementsInterface(classes, classes.get(call.getDefiningClass()), listenerDesc, new HashSet<>());
    }

    private static boolean implementsInterface(Map<String, ClassDef> classes, ClassDef type,
                                               String iface, Set<String> seen) {
        if (type == null || !seen.add(type.getType())) return false;
        if (type.getType().equals(iface)) return true;
        for (String itf : type.getInterfaces()) {
            if (itf.equals(iface)) return true;
            if (implementsInterface(classes, classes.get(itf), iface, seen)) return true;
        }
        return implementsInterface(classes, classes.get(type.getSuperclass()), iface, seen);
    }

    private record DataBeanGetters(String titleGetter, String targetIdGetter) {}
    private record LockActions(String lockDismiss, String lockSnooze, String listenerDismiss, String listenerSnooze) {}
    private record TopWindowContract(String instanceField, String showingField, String dismissMethod, String snoozeMethod) {}

    private static String findApplicationGetter(ClassDef application) {
        String match = null;
        for (Method m : application.getDirectMethods()) {
            int flags = m.getAccessFlags();
            if (!AccessFlags.PUBLIC.isSet(flags) || !AccessFlags.STATIC.isSet(flags)) continue;
            if (!m.getParameterTypes().isEmpty() || !D_APP.equals(m.getReturnType())) continue;
            if (match != null) return null;
            match = m.getName();
        }
        return match;
    }

    private static MethodReference findShowForceAlertCall(ClassDef service) {
        MethodReference found = null;
        for (Method m : service.getVirtualMethods()) {
            List<? extends CharSequence> params = m.getParameterTypes();
            if (params.size() != 1 || !D_NOTIFICATION_INFO.contentEquals(params.get(0))
                    || !"V".equals(m.getReturnType()) || m.getImplementation() == null) continue;
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (insn.getOpcode() != Opcode.INVOKE_STATIC && insn.getOpcode() != Opcode.INVOKE_STATIC_RANGE) continue;
                if (!(insn instanceof ReferenceInstruction ref)
                        || !(ref.getReference() instanceof MethodReference call)) continue;
                List<? extends CharSequence> p = call.getParameterTypes();
                if (p.size() == 4 && "Z".equals(call.getReturnType())
                        && D_CONTEXT.contentEquals(p.get(0))
                        && isObjectDesc(p.get(1)) && isObjectDesc(p.get(2)) && isObjectDesc(p.get(3))) {
                    if (found != null && !sameMethod(found, call)) return null;
                    found = call;
                }
            }
        }
        return found;
    }

    private static boolean verifyShowUiMethod(Method showMethod) {
        MethodImplementation impl = showMethod.getImplementation();
        if (impl == null) return false;
        boolean hasTag = false, startsLock = false;
        for (Instruction insn : impl.getInstructions()) {
            if (insn instanceof ReferenceInstruction ref) {
                if (ref.getReference() instanceof StringReference str && "showForceAlertUI".equals(str.getString())) {
                    hasTag = true;
                } else if (ref.getReference() instanceof MethodReference call
                        && D_LOCK_SCREEN.equals(call.getDefiningClass())
                        && call.getParameterTypes().size() == 4) {
                    startsLock = true;
                }
            }
        }
        return hasTag && startsLock;
    }

    private static String findStopRingMethod(ClassDef controller) {
        String match = null;
        for (Method m : controller.getDirectMethods()) {
            int flags = m.getAccessFlags();
            if (!AccessFlags.PUBLIC.isSet(flags) || !AccessFlags.STATIC.isSet(flags)) continue;
            List<? extends CharSequence> params = m.getParameterTypes();
            if (params.size() != 1 || !"Z".contentEquals(params.get(0)) || !"V".equals(m.getReturnType())
                    || m.getImplementation() == null) continue;
            boolean hasLog = false, stopsPlayer = false, cancelsVibrator = false;
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (insn instanceof ReferenceInstruction ref) {
                    if (ref.getReference() instanceof StringReference str
                            && str.getString().contains("stopRingtoneAndVibrate")) {
                        hasLog = true;
                    } else if (ref.getReference() instanceof MethodReference call) {
                        if ("Landroid/media/MediaPlayer;".equals(call.getDefiningClass()) && "stop".equals(call.getName())) {
                            stopsPlayer = true;
                        } else if ("Landroid/os/Vibrator;".equals(call.getDefiningClass()) && "cancel".equals(call.getName())) {
                            cancelsVibrator = true;
                        }
                    }
                }
            }
            if (hasLog && stopsPlayer && cancelsVibrator) {
                if (match != null) return null;
                match = m.getName();
            }
        }
        return match;
    }

    private static String findStopRingNoArgMethod(ClassDef controller, String stopWithBool) {
        String match = null;
        for (Method m : controller.getDirectMethods()) {
            int flags = m.getAccessFlags();
            if (!AccessFlags.PUBLIC.isSet(flags) || !AccessFlags.STATIC.isSet(flags)) continue;
            if (!m.getParameterTypes().isEmpty() || !"V".equals(m.getReturnType())
                    || m.getImplementation() == null) continue;
            List<Instruction> insns = new ArrayList<>();
            for (Instruction i : m.getImplementation().getInstructions()) insns.add(i);
            if (insns.size() != 3) continue;
            if (insns.get(0) instanceof NarrowLiteralInstruction lit && lit.getNarrowLiteral() == 0
                    && insns.get(1) instanceof ReferenceInstruction ref
                    && ref.getReference() instanceof MethodReference call
                    && controller.getType().equals(call.getDefiningClass())
                    && stopWithBool.equals(call.getName())
                    && call.getParameterTypes().size() == 1 && "Z".contentEquals(call.getParameterTypes().get(0))
                    && insns.get(2).getOpcode() == Opcode.RETURN_VOID) {
                if (match != null) return null;
                match = m.getName();
            }
        }
        return match;
    }

    private static DataBeanGetters findDataBeanGetters(ClassDef dataBean) {
        Method ctor = findDirectMethod(dataBean, "<init>", List.of(D_STRING, D_STRING, D_URI, "J"), "V");
        if (ctor == null || ctor.getImplementation() == null) return null;
        MethodImplementation impl = ctor.getImplementation();
        int regCount = impl.getRegisterCount();
        // Parameter registers for instance method (this, String title, String time, Uri ringtone, long targetId):
        // p0 = regCount - 6 (this), p1 = regCount - 5 (title), p2 = regCount - 4, p3 = regCount - 3, p4/p5 = regCount - 2 (targetId)
        int titleReg = regCount - 5;
        int targetIdReg = regCount - 2;
        FieldReference titleField = null;
        FieldReference targetIdField = null;
        for (Instruction insn : impl.getInstructions()) {
            if (insn instanceof ReferenceInstruction ref && insn instanceof TwoRegisterInstruction two
                    && ref.getReference() instanceof FieldReference field
                    && dataBean.getType().equals(field.getDefiningClass())) {
                if (insn.getOpcode() == Opcode.IPUT_OBJECT && two.getRegisterA() == titleReg
                        && D_STRING.equals(field.getType())) {
                    titleField = field;
                } else if (insn.getOpcode() == Opcode.IPUT_WIDE && two.getRegisterA() == targetIdReg
                        && "J".equals(field.getType())) {
                    targetIdField = field;
                }
            }
        }
        if (titleField == null || targetIdField == null) return null;
        String titleGetter = findGetter(dataBean, titleField, D_STRING);
        String targetIdGetter = findGetter(dataBean, targetIdField, "J");
        if (titleGetter == null || targetIdGetter == null) return null;
        return new DataBeanGetters(titleGetter, targetIdGetter);
    }

    private static String findTopWindowClass(Method showMethod, String dataBeanDesc, String listenerDesc) {
        MethodImplementation impl = showMethod.getImplementation();
        if (impl == null) return null;
        String found = null;
        for (Instruction insn : impl.getInstructions()) {
            if (insn.getOpcode() != Opcode.INVOKE_STATIC && insn.getOpcode() != Opcode.INVOKE_STATIC_RANGE) continue;
            if (!(insn instanceof ReferenceInstruction ref)
                    || !(ref.getReference() instanceof MethodReference call)) continue;
            List<? extends CharSequence> p = call.getParameterTypes();
            if (p.size() == 3 && "V".equals(call.getReturnType())
                    && D_CONTEXT.contentEquals(p.get(0))
                    && dataBeanDesc.contentEquals(p.get(1))
                    && listenerDesc.contentEquals(p.get(2))) {
                if (found != null && !found.equals(call.getDefiningClass())) return null;
                found = call.getDefiningClass();
            }
        }
        return found;
    }

    private static LockActions findLockScreenActions(ClassDef lockScreen, String controllerDesc,
                                                     String stopNoArgMethod, String listenerDesc) {
        String lockDismiss = null, lockSnooze = null;
        String listenerDismiss = null, listenerSnooze = null;
        List<Method> all = new ArrayList<>();
        for (Method m : lockScreen.getDirectMethods()) all.add(m);
        for (Method m : lockScreen.getVirtualMethods()) all.add(m);
        for (Method m : all) {
            int flags = m.getAccessFlags();
            if (AccessFlags.STATIC.isSet(flags) || !m.getParameterTypes().isEmpty()
                    || !"V".equals(m.getReturnType()) || m.getImplementation() == null) continue;
            boolean hasStopLog = false, hasLaterLog = false, callsStopRing = false, callsFinish = false;
            Set<String> listenerCalls = new HashSet<>();
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (insn instanceof ReferenceInstruction ref) {
                    if (ref.getReference() instanceof StringReference str) {
                        String text = str.getString();
                        if ("execute stopAlert".equals(text)) hasStopLog = true;
                        else if ("execute alertLater".equals(text)) hasLaterLog = true;
                    } else if (ref.getReference() instanceof MethodReference call) {
                        if (listenerDesc.equals(call.getDefiningClass())
                                && call.getParameterTypes().isEmpty() && "V".equals(call.getReturnType())) {
                            listenerCalls.add(call.getName());
                        } else if (controllerDesc.equals(call.getDefiningClass())
                                && stopNoArgMethod.equals(call.getName()) && call.getParameterTypes().isEmpty()) {
                            callsStopRing = true;
                        } else if ("Landroid/app/Activity;".equals(call.getDefiningClass())
                                && "finish".equals(call.getName()) && call.getParameterTypes().isEmpty()) {
                            callsFinish = true;
                        }
                    }
                }
            }
            if (!callsStopRing || !callsFinish || listenerCalls.size() != 1) continue;
            String listenerMethod = listenerCalls.iterator().next();
            if (hasStopLog && !hasLaterLog) {
                if (lockDismiss != null) return null;
                lockDismiss = m.getName();
                listenerDismiss = listenerMethod;
            } else if (hasLaterLog && !hasStopLog) {
                if (lockSnooze != null) return null;
                lockSnooze = m.getName();
                listenerSnooze = listenerMethod;
            }
        }
        if (lockDismiss == null || lockSnooze == null || listenerDismiss == null || listenerSnooze == null
                || listenerDismiss.equals(listenerSnooze)) {
            return null;
        }
        return new LockActions(lockDismiss, lockSnooze, listenerDismiss, listenerSnooze);
    }

    private static TopWindowContract findTopWindowContract(ClassDef topWindow, String listenerDesc,
                                                           String listenerDismiss, String listenerSnooze) {
        String instanceField = null, showingField = null;
        for (Field f : topWindow.getStaticFields()) {
            if (topWindow.getType().equals(f.getType())) {
                if (instanceField != null) return null;
                instanceField = f.getName();
            } else if ("Z".equals(f.getType())) {
                if (showingField != null) return null;
                showingField = f.getName();
            }
        }
        if (instanceField == null || showingField == null) return null;

        String dismissMethod = null, snoozeMethod = null;
        for (Method m : topWindow.getVirtualMethods()) {
            int flags = m.getAccessFlags();
            if (AccessFlags.STATIC.isSet(flags) || !m.getParameterTypes().isEmpty()
                    || !"V".equals(m.getReturnType()) || m.getImplementation() == null) continue;
            Set<String> listenerCalls = new HashSet<>();
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (insn instanceof ReferenceInstruction ref
                        && ref.getReference() instanceof MethodReference call
                        && listenerDesc.equals(call.getDefiningClass())
                        && call.getParameterTypes().isEmpty() && "V".equals(call.getReturnType())) {
                    listenerCalls.add(call.getName());
                }
            }
            if (listenerCalls.size() != 1) continue;
            String target = listenerCalls.iterator().next();
            if (listenerDismiss.equals(target)) {
                if (dismissMethod != null) return null;
                dismissMethod = m.getName();
            } else if (listenerSnooze.equals(target)) {
                if (snoozeMethod != null) return null;
                snoozeMethod = m.getName();
            }
        }
        if (dismissMethod == null || snoozeMethod == null || dismissMethod.equals(snoozeMethod)) return null;
        return new TopWindowContract(instanceField, showingField, dismissMethod, snoozeMethod);
    }

    private static String findGetter(ClassDef type, FieldReference targetField, String returnType) {
        String match = null;
        for (Method m : type.getVirtualMethods()) {
            int flags = m.getAccessFlags();
            if (!AccessFlags.PUBLIC.isSet(flags) || AccessFlags.STATIC.isSet(flags)
                    || AccessFlags.SYNTHETIC.isSet(flags) || AccessFlags.BRIDGE.isSet(flags)) continue;
            if (!m.getParameterTypes().isEmpty() || !returnType.equals(m.getReturnType())) continue;
            MethodImplementation impl = m.getImplementation();
            if (impl == null) continue;
            List<Instruction> insns = new ArrayList<>();
            for (Instruction i : impl.getInstructions()) insns.add(i);
            if (insns.size() != 2) continue;
            if (insns.get(0) instanceof ReferenceInstruction ref
                    && isInstanceGet(insns.get(0).getOpcode())
                    && ref.getReference() instanceof FieldReference field
                    && sameField(field, targetField)
                    && isReturnValue(insns.get(1).getOpcode())) {
                if (match != null) return null;
                match = m.getName();
            }
        }
        return match;
    }

    private static Method findDirectMethod(ClassDef owner, String name, List<String> params, String returnType) {
        for (Method m : owner.getDirectMethods()) {
            if (!name.equals(m.getName()) || !returnType.equals(m.getReturnType())) continue;
            List<? extends CharSequence> actual = m.getParameterTypes();
            if (actual.size() != params.size()) continue;
            boolean ok = true;
            for (int i = 0; i < params.size(); i++) {
                if (!params.get(i).contentEquals(actual.get(i))) { ok = false; break; }
            }
            if (ok) return m;
        }
        return null;
    }

    private static ClassDef findClass(List<DexBackedDexFile> cachedDexes, String[] sources, String descriptor)
            throws IOException {
        for (DexBackedDexFile dex : cachedDexes) {
            for (ClassDef type : dex.getClasses()) {
                if (descriptor.equals(type.getType())) return type;
            }
        }
        for (String source : sources) {
            if (source == null) continue;
            try (ZipFile archive = new ZipFile(source)) {
                Enumeration<? extends ZipEntry> entries = archive.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (!DEX.matcher(entry.getName()).matches()) continue;
                    try (BufferedInputStream in = new BufferedInputStream(archive.getInputStream(entry))) {
                        DexBackedDexFile dex = DexBackedDexFile.fromInputStream(null, in);
                        for (ClassDef type : dex.getClasses()) {
                            if (descriptor.equals(type.getType())) {
                                cachedDexes.add(dex);
                                return type;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean isObjectDesc(CharSequence desc) {
        return desc.length() >= 3 && desc.charAt(0) == 'L' && desc.charAt(desc.length() - 1) == ';';
    }

    private static boolean sameMethod(MethodReference a, MethodReference b) {
        return a.getDefiningClass().equals(b.getDefiningClass())
                && a.getName().equals(b.getName())
                && a.getReturnType().equals(b.getReturnType())
                && a.getParameterTypes().equals(b.getParameterTypes());
    }

    private static boolean sameField(FieldReference a, FieldReference b) {
        return a.getDefiningClass().equals(b.getDefiningClass())
                && a.getName().equals(b.getName())
                && a.getType().equals(b.getType());
    }

    private static boolean isInstanceGet(Opcode op) {
        return switch (op) {
            case IGET, IGET_WIDE, IGET_OBJECT, IGET_BOOLEAN, IGET_BYTE, IGET_CHAR, IGET_SHORT -> true;
            default -> false;
        };
    }

    private static boolean isReturnValue(Opcode op) {
        return op == Opcode.RETURN || op == Opcode.RETURN_WIDE || op == Opcode.RETURN_OBJECT;
    }

    private static String desc(String className) {
        return "L" + className.replace('.', '/') + ";";
    }

    private static String toClassName(String descriptor) {
        if (descriptor == null || descriptor.length() < 3 || !descriptor.startsWith("L") || !descriptor.endsWith(";")) {
            throw new IllegalArgumentException("Invalid class descriptor: " + descriptor);
        }
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private CalendarSymbolResolver() {}
}
