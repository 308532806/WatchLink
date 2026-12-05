package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.BufferedInputStream;
import java.io.IOException;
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
 * Dynamically resolves obfuscated symbols inside ColorOS MyDevices (com.heytap.mydevices 17.25.15+):
 * DeviceAppProviderQuery and DevicePlaceholderIconHelper are resolved in one APK pass.
 * No short class/method names are assumed, including on a cold cache.
 */
final class MyDevicesSymbolResolver {
    static final String SCHEMA = "mydevices-v2";
    private static final String D_STRING = "Ljava/lang/String;";
    private static final String D_LIST = "Ljava/util/List;";
    private static final List<String> PLACEHOLDER_ARGS = List.of(D_STRING,
            "Lcom/oplus/mydevices/domain/entities/device/DeviceType;", "Ljava/lang/Integer;");
    private static final Pattern DEX = Pattern.compile("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");

    record Symbols(String providerQueryClass, String placeholderIconClass,
                   String placeholderIconMethod, String source) {
        boolean ready() {
            return providerQueryClass != null && !providerQueryClass.isEmpty();
        }

        boolean placeholderReady() {
            return placeholderIconClass != null && !placeholderIconClass.isEmpty()
                    && placeholderIconMethod != null && !placeholderIconMethod.isEmpty();
        }

        Map<String, String> toMap() {
            Map<String, String> map = new HashMap<>();
            map.put("providerQueryClass", providerQueryClass == null ? "" : providerQueryClass);
            map.put("placeholderIconClass", placeholderIconClass == null ? "" : placeholderIconClass);
            map.put("placeholderIconMethod", placeholderIconMethod == null ? "" : placeholderIconMethod);
            return map;
        }

        static Symbols fromCache(Map<String, String> map) {
            if (map == null || !map.containsKey("placeholderIconClass")
                    || !map.containsKey("placeholderIconMethod")) return null;
            String cls = map.getOrDefault("providerQueryClass", "");
            return cls.isEmpty() ? null : new Symbols(cls, map.get("placeholderIconClass"),
                    map.get("placeholderIconMethod"), "CACHE");
        }
    }

    static Symbols resolve(AlarmObserverInstaller installer, ApkSymbolCache cache, String... sources) {
        String fp = cache == null ? null : ApkSymbolCache.fingerprint(SCHEMA, sources);
        if (cache != null) {
            Symbols cached = Symbols.fromCache(cache.read(fp));
            if (cached != null) return cached;
        }
        // The fingerprint cache is the fast path. Reflection alone cannot validate the
        // two string anchors or APK-wide uniqueness of a guessed obfuscated class.
        Symbols scanned = scanApk(sources);
        if (scanned != null && scanned.ready() && cache != null) {
            cache.write(fp, scanned.toMap());
        }
        return scanned;
    }

    static Symbols scanApk(String... sources) {
        if (sources == null || sources.length == 0) return null;
        Set<String> matches = new HashSet<>();
        Map<String, String> placeholders = new HashMap<>();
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
                                if (isDeviceAppProviderQuery(type)) {
                                    matches.add(toClassName(type.getType()));
                                }
                                String method = placeholderMethod(type);
                                if (method != null) placeholders.put(toClassName(type.getType()), method);
                            }
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            return null;
        }
        String iconClass = placeholders.size() == 1 ? placeholders.keySet().iterator().next() : "";
        return matches.size() == 1 ? new Symbols(matches.iterator().next(), iconClass,
                placeholders.getOrDefault(iconClass, ""), "DEX_SCAN") : null;
    }

    private static String placeholderMethod(ClassDef type) {
        String method = null;
        for (Method m : type.getMethods()) {
            if (!AccessFlags.STATIC.isSet(m.getAccessFlags()) && "I".equals(m.getReturnType())
                    && m.getParameterTypes().equals(PLACEHOLDER_ARGS)) {
                if (method != null) return null;
                method = m.getName();
            }
        }
        if (method == null) return null;
        boolean tag = false, failure = false;
        for (Method m : type.getMethods()) if (m.getImplementation() != null) {
            for (Instruction insn : m.getImplementation().getInstructions()) {
                if (insn instanceof ReferenceInstruction ref && ref.getReference() instanceof StringReference str) {
                    tag |= "DevicePlaceholderIconHelper".equals(str.getString());
                    failure |= "plugin default icon failed: ".equals(str.getString());
                }
            }
        }
        return tag && failure ? method : null;
    }

    private static boolean isDeviceAppProviderQuery(ClassDef type) {
        boolean hasAll = false;
        boolean hasById = false;
        boolean hasTag = false;
        for (Method m : type.getMethods()) {
            if (AccessFlags.STATIC.isSet(m.getAccessFlags())) continue;
            String name = m.getName();
            if ("queryAllDevices".equals(name)
                    && D_LIST.equals(m.getReturnType())
                    && m.getParameterTypes().size() == 1
                    && D_STRING.contentEquals(m.getParameterTypes().get(0))) {
                hasAll = true;
            } else if ("queryDeviceById".equals(name)
                    && D_STRING.equals(m.getReturnType())
                    && m.getParameterTypes().size() == 2
                    && D_STRING.contentEquals(m.getParameterTypes().get(0))
                    && D_STRING.contentEquals(m.getParameterTypes().get(1))) {
                hasById = true;
            }
            if (m.getImplementation() != null) {
                for (Instruction insn : m.getImplementation().getInstructions()) {
                    if (insn instanceof ReferenceInstruction ref && ref.getReference() instanceof StringReference str) {
                        if ("DeviceAppProviderQuery".equals(str.getString())) {
                            hasTag = true;
                        }
                    }
                }
            }
        }
        return hasAll && hasById && hasTag;
    }

    private static String toClassName(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private MyDevicesSymbolResolver() {}
}
