package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.*;
import java.util.*;

/** OHealth 6.11.11 phone-only collection and promotion UI. No shared data API hooks. */
final class OHealthPhoneSymbols {
    static final Set<String> KEYS = Set.of("PhoneStepInit", "PhoneStepRegister", "PhoneStepHistory",
            "PhoneStepRetry", "PhoneStepEvent", "PhoneStepObserver", "PhoneStepCardBind", "PhoneHeartInit");
    static final List<String> BIND_ARGS = List.of("Lcom/heytap/health/base/view/adapter/MultiLayoutAdapter$GeneralViewHolder;", "I", "Landroid/content/Context;");
    static void collect(ClassDef cls, Map<String,Set<String>> candidates) {
        String type = cls.getType(), name = type.substring(1, type.length()-1).replace('/', '.');
        boolean service = type.equals("Lcom/heytap/sports/step/stepdaemon/sensor/SportService;");
        boolean sensor = cls.getInterfaces().contains("Landroid/hardware/SensorEventListener;");
        boolean observer = "Landroid/database/ContentObserver;".equals(cls.getSuperclass());
        boolean stepCard = type.startsWith("Lcom/heytap/health/step/detail/ui/stephistory2/detailitem/");
        boolean heart = type.equals("Lcom/heytap/health/heartrate/ui/HeartRateHistoryDayFragment;");
        // The history utility is obfuscated outside the feature package, so inspect its ()V methods too.
        for (var m : cls.getMethods()) {
            if (m.getImplementation() == null || !m.getReturnType().equals("V")) continue;
            if (!service && !sensor && !observer && !stepCard && !heart
                    && ((m.getAccessFlags() & 8) == 0 || !m.getParameterTypes().isEmpty())) continue;
            Set<String> strings = new HashSet<>(), fields = new HashSet<>();
            for (var ins : m.getImplementation().getInstructions()) if (ins instanceof ReferenceInstruction ref) {
                if (ref.getReference() instanceof StringReference s) strings.add(s.getString());
                if (ref.getReference() instanceof FieldReference f) fields.add(f.getName());
            }
            String key = null;
            if (service && (m.getAccessFlags() & 8) == 0 && m.getParameterTypes().isEmpty()) {
                if (strings.containsAll(Set.of("android.hardware.sensor.stepcounter", "has no permission ACTIVITY_RECOGNITION"))) key = "PhoneStepInit";
                if (strings.containsAll(Set.of("countSensor, registerSucc = ", "initExtendStepCounter no STEP_PROVIDER: "))) key = "PhoneStepRegister";
            }
            if (strings.containsAll(Set.of("ExtendStepCounterUtil", "getHistoryData enter "))
                    && (m.getAccessFlags() & 8) != 0 && m.getParameterTypes().isEmpty()) key = "PhoneStepHistory";
            if (sensor && strings.contains("StepCounterListener")) {
                if (m.getParameterTypes().isEmpty() && strings.contains("activateSensor")) key = "PhoneStepRetry";
                if (m.getParameterTypes().equals(List.of("Landroid/hardware/SensorEvent;"))) key = "PhoneStepEvent";
            }
            if (observer && strings.contains("StepAppProviderObserver") && m.getName().equals("onChange")
                    && m.getParameterTypes().equals(List.of("Z"))) key = "PhoneStepObserver";
            if (stepCard && m.getParameterTypes().equals(BIND_ARGS)
                    && fields.containsAll(Set.of("step_perm_tips_title", "step_perm_tips_content", "step_perm_tips_enable"))) key = "PhoneStepCardBind";
            if (heart && m.getParameterTypes().equals(List.of("Landroid/view/View;"))
                    && fields.containsAll(Set.of("heart_measure_card", "cardHeartMeasureRecord"))) key = "PhoneHeartInit";
            if (key != null) candidates.get(key).add(name + "#" + m.getName());
        }
    }
    private OHealthPhoneSymbols() {}
}
