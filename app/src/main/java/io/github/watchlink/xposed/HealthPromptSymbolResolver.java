package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.*;
import java.io.BufferedInputStream;
import java.util.*;
import java.util.zip.ZipFile;

/** Huawei 17.0.10.330: notification prompts, not Android permissions or manual settings. */
final class HealthPromptSymbolResolver {
    static final Set<String> KEYS = Set.of("StepPrompts", "NoticePrompt", "BindNoticePrompt");
    static Map<String,String> resolve(ApkSymbolCache cache, String... paths) throws Exception {
        String fingerprint = ApkSymbolCache.fingerprint("health-prompts-v1", paths);
        Map<String,String> saved = cache == null ? Map.of() : cache.read(fingerprint);
        if (saved.keySet().containsAll(KEYS)) return available(saved);
        Map<String,Set<String>> matches = new HashMap<>();
        KEYS.forEach(key -> matches.put(key, new TreeSet<>()));
        for (String path : paths) try (ZipFile zip = new ZipFile(path)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (var in = new BufferedInputStream(zip.getInputStream(entry))) {
                    for (var cls : DexBackedDexFile.fromInputStream(null, in).getClasses()) collect(cls, matches);
                }
            }
        }
        Map<String,String> result = new HashMap<>();
        matches.forEach((key, values) -> result.put(key,
                values.size() == 1 || key.equals("StepPrompts") && values.size() == 2
                        ? String.join(";", values) : "!unavailable"));
        if (cache != null) cache.write(fingerprint, result);
        return available(result);
    }

    static void collect(ClassDef cls, Map<String,Set<String>> matches) {
        boolean main = cls.getType().equals("Lcom/huawei/health/MainActivity;");
        boolean card = "Lcom/huawei/health/health/utils/functionsetcard/AbstractBaseCardData;".equals(cls.getSuperclass());
        Set<String> factories = new HashSet<>();
        List<Method> methods = new ArrayList<>();
        for (var m : cls.getMethods()) {
            if (m.getImplementation() == null || (m.getAccessFlags() & 8) != 0) continue;
            boolean bind = m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of(
                    "Landroid/content/Context;", "Lcom/huawei/hwbasemgr/IBaseResponseCallback;"));
            if (!main && !card && !bind) continue;
            Set<String> strings = new HashSet<>(), fields = new HashSet<>(), calls = new HashSet<>();
            for (var ins : m.getImplementation().getInstructions()) if (ins instanceof ReferenceInstruction ref) {
                if (ref.getReference() instanceof StringReference s) strings.add(s.getString());
                if (ref.getReference() instanceof FieldReference f) fields.add(f.getName());
                if (ref.getReference() instanceof MethodReference call) calls.add(call.getName());
            }
            if (card && m.getReturnType().equals("V") && m.getParameterTypes().isEmpty()
                    && fields.containsAll(Set.of("step_message_switch_dialog", "IDS_steps_third_message_switch"))
                    && calls.contains("show")) matches.get("StepPrompts").add(symbol(cls, m));
            if (main && m.getParameterTypes().isEmpty()
                    && m.getReturnType().equals("Lcom/huawei/ui/commonui/dialog/CustomTextAlertDialog;")
                    && fields.containsAll(Set.of("IDS_hwh_agreement_ove_msg", "IDS_hw_me_settings_message_noticebar")))
                factories.add(m.getName());
            if (main && m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of("Z"))
                    && strings.contains("showOverseaOperationDialog minutes = ")) methods.add(m);
            if (bind && strings.containsAll(Set.of("chooseShowOpenNoticeBarMsgSwitchDialog, switchStatus = ",
                    "health_msg_switch_noticebar", "switch isn't close"))) matches.get("BindNoticePrompt").add(symbol(cls, m));
        }
        // Suppress the caller, not the factory: returning a null Dialog would crash its show().
        if (factories.size() == 1) for (var m : methods)
            for (var ins : m.getImplementation().getInstructions()) if (ins instanceof ReferenceInstruction ref
                    && ref.getReference() instanceof MethodReference call && call.getDefiningClass().equals(cls.getType())
                    && factories.contains(call.getName()) && call.getParameterTypes().isEmpty())
                matches.get("NoticePrompt").add(symbol(cls, m));
    }
    private static String symbol(ClassDef cls, Method m) {
        return cls.getType().substring(1, cls.getType().length()-1).replace('/', '.') + "#" + m.getName();
    }
    private static Map<String,String> available(Map<String,String> values) {
        Map<String,String> result = new HashMap<>(values); result.values().removeIf("!unavailable"::equals); return result;
    }
    private HealthPromptSymbolResolver() {}
}
