package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Modifier;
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
 * Resolves Huawei Health watch-face trial, decrypt/dump, and designer local-install symbols.
 * Fast path is verified against 17.0.11.300; on future host updates it structurally scans the
 * APK DEX files and caches the discovered mappings.
 */
final class WatchFaceSymbolResolver {
    static final String SCHEMA = "watchface-v3";
    private static final String D_TRYOUT_BEAN = "Lcom/huawei/watchface/mvp/model/datatype/TryoutBean;";
    private static final String D_FILE = "Ljava/io/File;";
    private static final String D_STRING = "Ljava/lang/String;";
    private static final String D_OBJECT = "Ljava/lang/Object;";
    private static final String D_CONTEXT = "Landroid/content/Context;";
    private static final String D_ACTIVITY = "Landroid/app/Activity;";
    private static final String D_URI = "Landroid/net/Uri;";
    private static final String D_BYTES = "[B";
    private static final String D_VOID = "V";
    private static final String D_BOOLEAN = "Z";
    private static final String D_INT = "I";
    private static final Pattern DEX = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");

    record Symbols(String tryOutClass, String startMethod, String paidMethod, String supportMethod,
                   String btManagerClass, String btSupportMethod,
                   String btOperateMethod,
                   String filePullerClass, String deleteFileMethod,
                   String decryptClass, String decryptMethod,
                   String signatureClass, String signatureMethod,
                   String designerHelperClass, String designerInstanceMethod,
                   String designerInstallMethod, String installCallbackClass,
                   String source) {
        boolean complete() {
            return hasCoreDumpAndInstall()
                    && notEmpty(tryOutClass) && notEmpty(startMethod) && notEmpty(paidMethod)
                    && notEmpty(supportMethod) && notEmpty(btSupportMethod)
                    && notEmpty(signatureClass) && notEmpty(signatureMethod);
        }

        boolean hasCoreDumpAndInstall() {
            return notEmpty(btManagerClass) && notEmpty(btOperateMethod)
                    && notEmpty(filePullerClass) && notEmpty(deleteFileMethod)
                    && notEmpty(decryptClass) && notEmpty(decryptMethod)
                    && notEmpty(designerHelperClass) && notEmpty(designerInstanceMethod)
                    && notEmpty(designerInstallMethod) && notEmpty(installCallbackClass);
        }

        boolean usable() {
            return notEmpty(btOperateMethod) || notEmpty(decryptMethod) || notEmpty(startMethod);
        }

        Map<String, String> toMap() {
            Map<String, String> map = new HashMap<>();
            map.put("tryOutClass", empty(tryOutClass));
            map.put("startMethod", empty(startMethod));
            map.put("paidMethod", empty(paidMethod));
            map.put("supportMethod", empty(supportMethod));
            map.put("btManagerClass", empty(btManagerClass));
            map.put("btSupportMethod", empty(btSupportMethod));
            map.put("btOperateMethod", empty(btOperateMethod));
            map.put("filePullerClass", empty(filePullerClass));
            map.put("deleteFileMethod", empty(deleteFileMethod));
            map.put("decryptClass", empty(decryptClass));
            map.put("decryptMethod", empty(decryptMethod));
            map.put("signatureClass", empty(signatureClass));
            map.put("signatureMethod", empty(signatureMethod));
            map.put("designerHelperClass", empty(designerHelperClass));
            map.put("designerInstanceMethod", empty(designerInstanceMethod));
            map.put("designerInstallMethod", empty(designerInstallMethod));
            map.put("installCallbackClass", empty(installCallbackClass));
            return map;
        }

        static Symbols fromCache(Map<String, String> map) {
            if (map == null || map.isEmpty()) return null;
            Symbols symbols = new Symbols(
                    map.getOrDefault("tryOutClass", ""),
                    map.getOrDefault("startMethod", ""),
                    map.getOrDefault("paidMethod", ""),
                    map.getOrDefault("supportMethod", ""),
                    map.getOrDefault("btManagerClass", ""),
                    map.getOrDefault("btSupportMethod", ""),
                    map.getOrDefault("btOperateMethod", ""),
                    map.getOrDefault("filePullerClass", ""),
                    map.getOrDefault("deleteFileMethod", ""),
                    map.getOrDefault("decryptClass", ""),
                    map.getOrDefault("decryptMethod", ""),
                    map.getOrDefault("signatureClass", ""),
                    map.getOrDefault("signatureMethod", ""),
                    map.getOrDefault("designerHelperClass", ""),
                    map.getOrDefault("designerInstanceMethod", ""),
                    map.getOrDefault("designerInstallMethod", ""),
                    map.getOrDefault("installCallbackClass", ""),
                    "CACHE");
            return symbols.hasCoreDumpAndInstall() ? symbols : null;
        }

        private static boolean notEmpty(String value) {
            return value != null && !value.isEmpty();
        }

        private static String empty(String value) {
            return value == null ? "" : value;
        }
    }

    static Symbols resolve(ClassLoader loader, ApkSymbolCache cache, String[] sources) {
        String fingerprint = cache == null ? null : ApkSymbolCache.fingerprint(SCHEMA, sources);
        if (cache != null) {
            Symbols cached = Symbols.fromCache(cache.read(fingerprint));
            if (cached != null) return cached;
        }
        Symbols fast = fastPath(loader);
        if (fast != null && fast.complete()) {
            if (cache != null) cache.write(fingerprint, fast.toMap());
            return fast;
        }
        Symbols scanned = scanApk(sources);
        Symbols result = scanned != null && fast != null ? merge(scanned, fast)
                : scanned != null ? scanned : fast;
        if (result != null && result.hasCoreDumpAndInstall() && cache != null) {
            cache.write(fingerprint, result.toMap());
        }
        return result != null && result.usable() ? result : null;
    }

    private static Symbols fastPath(ClassLoader loader) {
        if (loader == null) return null;
        try {
            Class<?> tryOut = Class.forName("com.huawei.watchface.l2", false, loader);
            Class<?> bean = Class.forName("com.huawei.watchface.mvp.model.datatype.TryoutBean", false, loader);
            Class<?> bt = Class.forName("com.huawei.watchface.api.HwWatchFaceBtManager", false, loader);
            Class<?> info = Class.forName("com.huawei.watchface.mvp.model.datatype.WatchResourcesInfo", false, loader);
            Class<?> callback = Class.forName("com.huawei.watchface.utils.callback.IBaseResponseCallback", false, loader);
            Class<?> puller = Class.forName("com.huawei.watchface.mvp.model.filedownload.FilePuller", false, loader);
            Class<?> drm = Class.forName("com.huawei.watchface.o0", false, loader);
            Class<?> signature = Class.forName("com.huawei.watchface.m2", false, loader);
            Class<?> designer = Class.forName("com.huawei.watchface.g2", false, loader);
            Class<?> installCb = Class.forName("com.huawei.watchface.api.HwWatchFaceManager$4", false, loader);
            if (tryOut.getClassLoader() != loader || bean.getClassLoader() != loader
                    || bt.getClassLoader() != loader || info.getClassLoader() != loader
                    || callback.getClassLoader() != loader || puller.getClassLoader() != loader
                    || drm.getClassLoader() != loader || signature.getClassLoader() != loader
                    || designer.getClassLoader() != loader || installCb.getClassLoader() != loader) {
                return null;
            }
            java.lang.reflect.Method start = tryOut.getDeclaredMethod("f", bean);
            java.lang.reflect.Method paid = tryOut.getDeclaredMethod("e", String.class, String.class);
            java.lang.reflect.Method support = tryOut.getDeclaredMethod("m");
            java.lang.reflect.Method btSupport = bt.getDeclaredMethod("isSupportTryOut");
            java.lang.reflect.Method btOperate = bt.getDeclaredMethod("operateDevice",
                    info, int.class, callback, boolean.class, boolean.class);
            java.lang.reflect.Method delete = puller.getDeclaredMethod("deleteFile", String.class);
            java.lang.reflect.Method decrypt = drm.getDeclaredMethod("a", File.class);
            java.lang.reflect.Method requestSignature = signature.getDeclaredMethod("a",
                    String.class, String.class, int.class, boolean.class);
            java.lang.reflect.Method designerInstance = designer.getDeclaredMethod("b", android.content.Context.class);
            java.lang.reflect.Method designerInstall = designer.getDeclaredMethod("b",
                    android.app.Activity.class, String.class, android.net.Uri.class);
            java.lang.reflect.Method onResponse = installCb.getDeclaredMethod("onResponse",
                    int.class, Object.class);
            if (start.getReturnType() != void.class || paid.getReturnType() != void.class
                    || support.getReturnType() != boolean.class || btSupport.getReturnType() != boolean.class
                    || btOperate.getReturnType() != void.class
                    || delete.getReturnType() != void.class || decrypt.getReturnType() != byte[].class
                    || requestSignature.getReturnType() != boolean.class
                    || !Modifier.isStatic(decrypt.getModifiers())
                    || !Modifier.isStatic(designerInstance.getModifiers())
                    || designerInstance.getReturnType() != designer
                    || onResponse.getReturnType() != void.class) {
                return null;
            }
            return new Symbols(
                    tryOut.getName(), start.getName(), paid.getName(), support.getName(),
                    bt.getName(), btSupport.getName(), btOperate.getName(),
                    puller.getName(), delete.getName(), drm.getName(), decrypt.getName(),
                    signature.getName(), requestSignature.getName(),
                    designer.getName(), designerInstance.getName(), designerInstall.getName(),
                    installCb.getName(), "FAST_PATH");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError miss) {
            return null;
        }
    }

    private static Symbols scanApk(String[] sources) {
        if (sources == null || sources.length == 0) return null;
        Set<String> tryOutClasses = new HashSet<>();
        Set<String> startMethods = new HashSet<>();
        Set<String> paidMethods = new HashSet<>();
        Set<String> supportMethods = new HashSet<>();
        Set<String> btOperateMethods = new HashSet<>();
        Set<String> pullerClasses = new HashSet<>();
        Set<String> deleteMethods = new HashSet<>();
        Set<String> decryptClasses = new HashSet<>();
        Set<String> decryptMethods = new HashSet<>();
        Set<String> signatureClasses = new HashSet<>();
        Set<String> signatureMethods = new HashSet<>();
        Set<String> designerClasses = new HashSet<>();
        Set<String> designerInstanceMethods = new HashSet<>();
        Set<String> designerInstallMethods = new HashSet<>();
        Set<String> installCallbackClasses = new HashSet<>();
        try {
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
                                String typeDescriptor = type.getType();
                                String className = toClassName(typeDescriptor);
                                boolean isWatchFaceManagerInner =
                                        className.startsWith("com.huawei.watchface.api.HwWatchFaceManager$");
                                boolean classHasApplySuccess = false;
                                boolean classHasOnResponse = false;
                                String candidateDesignerInstance = "";
                                String candidateDesignerInstall = "";
                                boolean classHasDesignerZipMarker = false;
                                boolean classHasDesignerSlotMarker = false;

                                for (Method method : type.getMethods()) {
                                    List<? extends CharSequence> params = method.getParameterTypes();
                                    if (isWatchFaceManagerInner
                                            && "onResponse".equals(method.getName())
                                            && D_VOID.equals(method.getReturnType())
                                            && params.size() == 2
                                            && D_INT.contentEquals(params.get(0))
                                            && D_OBJECT.contentEquals(params.get(1))) {
                                        classHasOnResponse = true;
                                    }
                                    if (Modifier.isStatic(method.getAccessFlags())
                                            && typeDescriptor.equals(method.getReturnType())
                                            && params.size() == 1
                                            && D_CONTEXT.contentEquals(params.get(0))) {
                                        candidateDesignerInstance = method.getName();
                                    }
                                    if (method.getImplementation() == null) continue;
                                    boolean startMarker = false;
                                    boolean paidMarker = false;
                                    boolean supportMarker = false;
                                    boolean btOperateMarker = false;
                                    boolean pullerMarker = false;
                                    boolean decryptMarker = false;
                                    boolean signatureMarker = false;
                                    boolean drmTag = false;
                                    boolean methodHasDesignerZip = false;
                                    boolean methodHasDesignerSlot = false;
                                    for (Instruction insn : method.getImplementation().getInstructions()) {
                                        if (!(insn instanceof ReferenceInstruction ref)
                                                || !(ref.getReference() instanceof StringReference text)) continue;
                                        String value = text.getString();
                                        if ("startTryOutService -- enter".equals(value)) startMarker = true;
                                        else if ("dealTryoutWatchPaidSuccess -- enter.hitopId:".equals(value)) paidMarker = true;
                                        else if ("isSystemParamsSupportTryOut -- supportTryOutJson:".equals(value)) supportMarker = true;
                                        else if ("operateDevice() enter.".equals(value)) btOperateMarker = true;
                                        else if ("deleteFile pathName is empty".equals(value)) pullerMarker = true;
                                        else if ("getDecryptFile() --encryptFile do not exists".equals(value)) decryptMarker = true;
                                        else if ("requestWatchfaceSignature hiTopId:".equals(value)) signatureMarker = true;
                                        else if ("DrmGcmUtils".equals(value)) drmTag = true;
                                        else if (value.startsWith("unzipWatchFaceFile() start time start Zip")) {
                                            methodHasDesignerZip = true;
                                            classHasDesignerZipMarker = true;
                                        } else if ("000000001".equals(value)) {
                                            methodHasDesignerSlot = true;
                                            classHasDesignerSlotMarker = true;
                                        } else if (isWatchFaceManagerInner
                                                && ("Apply watchFace success.".equals(value)
                                                || value.contains("mInstallWatchFaceCallback"))) {
                                            classHasApplySuccess = true;
                                        }
                                    }
                                    if (startMarker && D_VOID.equals(method.getReturnType())
                                            && params.size() == 1
                                            && D_TRYOUT_BEAN.contentEquals(params.get(0))) {
                                        tryOutClasses.add(className);
                                        startMethods.add(method.getName());
                                    }
                                    if (paidMarker && D_VOID.equals(method.getReturnType())
                                            && params.size() == 2
                                            && D_STRING.contentEquals(params.get(0))
                                            && D_STRING.contentEquals(params.get(1))) {
                                        tryOutClasses.add(className);
                                        paidMethods.add(method.getName());
                                    }
                                    if (supportMarker && D_BOOLEAN.equals(method.getReturnType())
                                            && params.isEmpty()) {
                                        tryOutClasses.add(className);
                                        supportMethods.add(method.getName());
                                    }
                                    if (btOperateMarker && D_VOID.equals(method.getReturnType())
                                            && params.size() == 5) {
                                        btOperateMethods.add(method.getName());
                                    }
                                    if (pullerMarker && D_VOID.equals(method.getReturnType())
                                            && params.size() == 1
                                            && D_STRING.contentEquals(params.get(0))) {
                                        pullerClasses.add(className);
                                        deleteMethods.add(method.getName());
                                    }
                                    if (decryptMarker && drmTag && D_BYTES.equals(method.getReturnType())
                                            && params.size() == 1
                                            && D_FILE.contentEquals(params.get(0))) {
                                        decryptClasses.add(className);
                                        decryptMethods.add(method.getName());
                                    }
                                    if (signatureMarker && D_BOOLEAN.equals(method.getReturnType())
                                            && params.size() == 4
                                            && D_STRING.contentEquals(params.get(0))
                                            && D_STRING.contentEquals(params.get(1))
                                            && D_INT.contentEquals(params.get(2))
                                            && D_BOOLEAN.contentEquals(params.get(3))) {
                                        signatureClasses.add(className);
                                        signatureMethods.add(method.getName());
                                    }
                                    if (params.size() == 3
                                            && D_ACTIVITY.contentEquals(params.get(0))
                                            && D_STRING.contentEquals(params.get(1))
                                            && D_URI.contentEquals(params.get(2))
                                            && (methodHasDesignerZip || methodHasDesignerSlot)) {
                                        candidateDesignerInstall = method.getName();
                                    }
                                }
                                if (classHasDesignerZipMarker && classHasDesignerSlotMarker
                                        && !candidateDesignerInstance.isEmpty()
                                        && !candidateDesignerInstall.isEmpty()) {
                                    designerClasses.add(className);
                                    designerInstanceMethods.add(candidateDesignerInstance);
                                    designerInstallMethods.add(candidateDesignerInstall);
                                }
                                if (isWatchFaceManagerInner && classHasOnResponse && classHasApplySuccess) {
                                    installCallbackClasses.add(className);
                                }
                            }
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            return null;
        }
        return new Symbols(
                unique(tryOutClasses), unique(startMethods), unique(paidMethods),
                unique(supportMethods), "com.huawei.watchface.api.HwWatchFaceBtManager", "isSupportTryOut",
                unique(btOperateMethods),
                unique(pullerClasses), unique(deleteMethods), unique(decryptClasses),
                unique(decryptMethods), unique(signatureClasses), unique(signatureMethods),
                unique(designerClasses), unique(designerInstanceMethods), unique(designerInstallMethods),
                unique(installCallbackClasses), "DEX_SCAN");
    }

    private static Symbols merge(Symbols primary, Symbols fallback) {
        return new Symbols(
                pick(primary.tryOutClass(), fallback.tryOutClass()),
                pick(primary.startMethod(), fallback.startMethod()),
                pick(primary.paidMethod(), fallback.paidMethod()),
                pick(primary.supportMethod(), fallback.supportMethod()),
                pick(primary.btManagerClass(), fallback.btManagerClass()),
                pick(primary.btSupportMethod(), fallback.btSupportMethod()),
                pick(primary.btOperateMethod(), fallback.btOperateMethod()),
                pick(primary.filePullerClass(), fallback.filePullerClass()),
                pick(primary.deleteFileMethod(), fallback.deleteFileMethod()),
                pick(primary.decryptClass(), fallback.decryptClass()),
                pick(primary.decryptMethod(), fallback.decryptMethod()),
                pick(primary.signatureClass(), fallback.signatureClass()),
                pick(primary.signatureMethod(), fallback.signatureMethod()),
                pick(primary.designerHelperClass(), fallback.designerHelperClass()),
                pick(primary.designerInstanceMethod(), fallback.designerInstanceMethod()),
                pick(primary.designerInstallMethod(), fallback.designerInstallMethod()),
                pick(primary.installCallbackClass(), fallback.installCallbackClass()),
                primary.source());
    }

    private static String pick(String primary, String fallback) {
        return primary == null || primary.isEmpty() ? fallback : primary;
    }

    private static String unique(Set<String> items) {
        return items.size() == 1 ? items.iterator().next() : "";
    }

    private static String toClassName(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private WatchFaceSymbolResolver() {}
}
