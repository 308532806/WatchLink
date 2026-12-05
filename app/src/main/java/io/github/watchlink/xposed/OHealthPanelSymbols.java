package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import java.util.*;

/** Collected during OHealthSymbolResolver's single APK traversal; never guesses R8 names. */
final class OHealthPanelSymbols {
    static final String ACTIVITY = "Lcom/heytap/health/linkage/ui/DeviceDetailsActivity;";
    static final String PANEL = "Lcom/heytap/health/linkage/ui/DeviceDetailsPanelActivity;";
    static final String VM = "Lcom/heytap/health/linkage/ui/DeviceDetailsViewModel;";
    static final Set<String> KEYS = Set.of("PanelActionClick", "PanelTitleField", "PanelNotifyBeans",
            "PanelBean", "PanelBeanType", "PanelBeanConnect", "PanelBeanTitleRes", "PanelBeanSku",
            "PanelBeanIcon2d", "PanelBeanLoad3d", "PanelBeanTitle", "PanelFunctionCard",
            "PanelBeanSummaryRes", "PanelBeanActionId", "PanelBatteryItem", "PanelWatchFaceCard");
    private final Map<String, ClassDef> classes = new HashMap<>();
    private final Map<String, Set<String>> hits = new HashMap<>();
    OHealthPanelSymbols() { for (String key : KEYS) hits.put(key, new HashSet<>()); }

    void collect(ClassDef c) {
        boolean retain = Set.of(ACTIVITY, PANEL, VM).contains(c.getType());
        List<String> fields = new ArrayList<>();
        for (Field f : c.getFields()) if ((f.getAccessFlags() & 8) == 0) fields.add(f.getType());
        if (fields.size() == 3 && new HashSet<>(fields).equals(Set.of("I", "Ljava/lang/String;", "Z"))) retain = true;
        if ("Lcom/heytap/sporthealth/blib/adapter/vb/JViewBean;".equals(c.getSuperclass())
                && fields.contains("Lcom/heytap/health/linkage/ui/DeviceWatchFaceAdapter;")) {
            add("PanelWatchFaceCard", javaName(c.getType())); retain = true;
        }
        Set<String> strings = new HashSet<>(); boolean layout = false;
        for (Method m : c.getMethods()) if (m.getImplementation() != null) {
            Set<String> texts = strings(m); strings.addAll(texts);
            if (m.getName().equals("toString") && m.getReturnType().equals("Ljava/lang/String;")
                    && m.getParameterTypes().isEmpty() && texts.contains("DeviceDetailsBean{type=")) {
                add("PanelBean", javaName(c.getType())); retain = true;
            }
            for (Instruction i : m.getImplementation().getInstructions()) if (i instanceof ReferenceInstruction r
                    && r.getReference() instanceof FieldReference f && f.getName().equals("item_fuctions_pannel")) layout = true;
            if (c.getType().equals(ACTIVITY) && shape(m, "V", "Ljava/lang/Integer;") && texts.contains("ActionClick but device is null")) add("PanelActionClick", symbol(m));
            if (c.getType().equals(PANEL) && shape(m, "V", "Ljava/util/List;") && texts.contains("deviceInfoBeans")) add("PanelNotifyBeans", symbol(m));
            if (c.getType().equals(ACTIVITY) && shape(m, "V") && texts.containsAll(Set.of("device_id", "device_title")))
                nextField(m, "device_title", ACTIVITY, "Ljava/lang/String;", false).forEach(f -> add("PanelTitleField", f));
        }
        if (layout && strings.containsAll(Set.of("actionBean", "functions"))) { add("PanelFunctionCard", javaName(c.getType())); retain = true; }
        if (retain) classes.put(c.getType(), c);
    }

    void finish(Map<String, Set<String>> candidates) {
        ClassDef bean = resolvedClass("PanelBean"), function = resolvedClass("PanelFunctionCard");
        if (bean != null) {
            Map<String, String> anchors = Map.of("PanelBeanType", "DeviceDetailsBean{type=", "PanelBeanConnect", ", connectStatus=",
                    "PanelBeanTitleRes", ", title=", "PanelBeanSku", ", skuCode='", "PanelBeanIcon2d", "', icon2dUrl='", "PanelBeanLoad3d", "', load3d=");
            for (Method m : bean.getMethods()) if (m.getName().equals("toString")) for (var e : anchors.entrySet()) {
                String type = e.getKey().equals("PanelBeanLoad3d") ? "Z" : e.getKey().equals("PanelBeanSku") || e.getKey().equals("PanelBeanIcon2d") ? "Ljava/lang/String;" : "I";
                nextField(m, e.getValue(), bean.getType(), type, true).forEach(f -> add(e.getKey(), f));
            }
            Method notify = resolvedMethod("PanelNotifyBeans");
            String title = unique("PanelTitleField");
            if (notify != null && title != null) {
                Set<Integer> titleRegisters = new HashSet<>();
                for (Instruction i : notify.getImplementation().getInstructions()) {
                    if (i instanceof ReferenceInstruction r && r.getReference() instanceof FieldReference f && i instanceof TwoRegisterInstruction regs) {
                        if (i.getOpcode() == Opcode.IGET_OBJECT && f.getDefiningClass().equals(ACTIVITY) && f.getName().equals(title)) titleRegisters.add(regs.getRegisterA());
                        else if (i.getOpcode() == Opcode.IPUT_OBJECT && f.getDefiningClass().equals(bean.getType()) && f.getType().equals("Ljava/lang/String;") && titleRegisters.contains(regs.getRegisterA())) add("PanelBeanTitle", f.getName());
                    }
                    if ((i.getOpcode() == Opcode.MOVE_OBJECT || i.getOpcode() == Opcode.MOVE_OBJECT_FROM16 || i.getOpcode() == Opcode.MOVE_OBJECT_16) && i instanceof TwoRegisterInstruction regs) {
                        if (titleRegisters.contains(regs.getRegisterB())) titleRegisters.add(regs.getRegisterA()); else titleRegisters.remove(regs.getRegisterA());
                    } else if (i.getOpcode().setsRegister() && i instanceof OneRegisterInstruction reg
                            && !(i instanceof ReferenceInstruction r && r.getReference() instanceof FieldReference f && f.getDefiningClass().equals(ACTIVITY) && f.getName().equals(title))) titleRegisters.remove(reg.getRegisterA());
                }
            }
            if (function != null) for (Method m : function.getMethods()) if ((m.getAccessFlags() & 8) == 0 && m.getImplementation() != null) {
                boolean afterDivider = false, beforeBoolean = true; String lastInt = null;
                for (Instruction i : m.getImplementation().getInstructions()) if (i instanceof ReferenceInstruction r) {
                    if (r.getReference() instanceof FieldReference f) {
                        if (f.getName().equals("dividing_line")) afterDivider = true;
                        if (i.getOpcode() == Opcode.IGET && f.getDefiningClass().equals(bean.getType()) && f.getType().equals("I")) {
                            lastInt = f.getName(); if (afterDivider && beforeBoolean) add("PanelBeanSummaryRes", lastInt);
                        }
                        if (f.getName().equals("device_info_setting_title") && lastInt != null) add("PanelBeanActionId", lastInt);
                    }
                    if (afterDivider && r.getReference() instanceof MethodReference call && call.getDefiningClass().equals("Ljava/lang/Boolean;") && call.getName().equals("valueOf")) beforeBoolean = false;
                }
            }
            ClassDef vm = classes.get(VM);
            List<Method> constructors = new ArrayList<>();
            if (vm != null) for (Method m : vm.getMethods()) if (shape(m, bean.getType(), "I")) constructors.add(m);
            if (constructors.size() == 1 && constructors.get(0).getImplementation() != null)
                for (Instruction i : constructors.get(0).getImplementation().getInstructions()) if (i.getOpcode() == Opcode.NEW_INSTANCE && i instanceof ReferenceInstruction r && r.getReference() instanceof TypeReference t) {
                    ClassDef c = classes.get(t.getType()); if (c == null) continue;
                    List<String> fields = new ArrayList<>(); for (Field f : c.getFields()) if ((f.getAccessFlags() & 8) == 0) fields.add(f.getType());
                    if (fields.size() == 3 && new HashSet<>(fields).equals(Set.of("I", "Ljava/lang/String;", "Z"))) add("PanelBatteryItem", javaName(c.getType()));
                }
        }
        hits.forEach((key, values) -> candidates.get(key).addAll(values));
    }
    private Set<String> nextField(Method m, String anchor, String owner, String type, boolean read) {
        Set<String> result = new HashSet<>(); boolean armed = false;
        if (m.getImplementation() == null) return result;
        for (Instruction i : m.getImplementation().getInstructions()) if (i instanceof ReferenceInstruction r) {
            if (r.getReference() instanceof StringReference s && s.getString().equals(anchor)) armed = true;
            else if (armed && r.getReference() instanceof FieldReference f && f.getDefiningClass().equals(owner)
                    && i.getOpcode().name().startsWith(read ? "IGET" : "IPUT")) {
                if (f.getType().equals(type)) result.add(f.getName()); armed = false;
            }
        }
        return result;
    }
    private ClassDef resolvedClass(String key) { String name = unique(key); return name == null ? null : classes.get("L" + name.replace('.', '/') + ";"); }
    private Method resolvedMethod(String key) {
        String value = unique(key); if (value == null) return null; String[] parts = value.split("#");
        ClassDef c = classes.get("L" + parts[0].replace('.', '/') + ";");
        List<Method> ms = new ArrayList<>(); if (c != null) for (Method m : c.getMethods()) if (m.getName().equals(parts[1]) && shape(m,"V","Ljava/util/List;")) ms.add(m);
        return ms.size() == 1 ? ms.get(0) : null;
    }
    private String unique(String key) { Set<String> v = hits.get(key); return v.size() == 1 ? v.iterator().next() : null; }
    private void add(String key, String value) { hits.get(key).add(value); }
    private static boolean shape(Method m, String result, String... args) { return (m.getAccessFlags() & 8) == 0 && m.getReturnType().equals(result) && m.getParameterTypes().equals(List.of(args)); }
    private static String symbol(Method m) { return javaName(m.getDefiningClass()) + "#" + m.getName(); }
    private static String javaName(String descriptor) { return descriptor.substring(1, descriptor.length() - 1).replace('/', '.'); }
    private static Set<String> strings(Method m) {
        Set<String> out = new HashSet<>(); if (m.getImplementation() != null) for (Instruction i : m.getImplementation().getInstructions())
            if (i instanceof ReferenceInstruction r && r.getReference() instanceof StringReference s) out.add(s.getString());
        return out;
    }
}
