package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter;
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c;
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static io.github.watchlink.xposed.HealthBatterySymbols.DESCRIPTOR;
import static org.junit.Assert.assertEquals;

public class HealthBatterySymbolsTest {
    private static final String MAP = "Ljava/util/Map;";
    private static final String OBJECT = "Ljava/lang/Object;";

    private static HealthBatterySymbols resolve(ImmutableMethod... methods) {
        return HealthBatterySymbols.inspect(new ImmutableClassDef(DESCRIPTOR, 1, OBJECT,
                List.of(), null, Set.of(), List.of(), List.of(methods)));
    }

    private static ImmutableMethod method(String name, int access, List<String> args, String result, Instruction... body) {
        return new ImmutableMethod(DESCRIPTOR, name, args.stream()
                .map(s -> new ImmutableMethodParameter(s, Set.of(), null)).toList(), result,
                access, Set.of(), Set.of(), new ImmutableMethodImplementation(4, List.of(body), List.of(), List.of()));
    }

    private static Instruction string(String value) {
        return new ImmutableInstruction21c(Opcode.CONST_STRING, 0, new ImmutableStringReference(value));
    }

    private static Instruction map(String name) {
        return new ImmutableInstruction21c(Opcode.SGET_OBJECT, 0, new ImmutableFieldReference(DESCRIPTOR, name, MAP));
    }

    private static ImmutableMethod alert(String name, String key) {
        return method(name, 2, List.of("Lcom/huawei/health/devicemgr/business/entity/DeviceInfo;",
                        DESCRIPTOR.replace(";", "$Renamed;")), "Z",
                string("showFullBatteryNotify break by "),
                string("huaweischeme://healthapp/home/device?deviceStatusParamKey=" + key));
    }

    private static ImmutableMethod charge(String name, String otherField) {
        return method(name, 1, List.of("Ljava/lang/String;", "I"), "V",
                string("putChargeByIdentify, identify is null"), map("charging"), map(otherField),
                new ImmutableInstruction35c(Opcode.INVOKE_INTERFACE, 3, 0, 1, 2, 0, 0,
                        new ImmutableMethodReference(MAP, "put", List.of(OBJECT, OBJECT), OBJECT)));
    }

    @Test public void identifiesTheFullAlertAndTheMapUsedByTheChargeWriter() {
        assertEquals(new HealthBatterySymbols("full", HealthBatterySymbols.MANAGER + "$Renamed", "put", "charging"),
                resolve(alert("full", "full_battery"), alert("low", "low_battery"), charge("put", "charging")));
    }

    @Test public void rejectsAmbiguousMethodsOrFieldsIndependently() {
        var full = alert("full", "full_battery");
        var put = charge("put", "charging");
        assertEquals("", resolve(full, alert("other", "full_battery"), put).fullMethod());
        assertEquals("put", resolve(full, alert("other", "full_battery"), put).chargeMethod());
        assertEquals("", resolve(full, put, charge("other", "charging")).chargeField());
        assertEquals(new HealthBatterySymbols("full", HealthBatterySymbols.MANAGER + "$Renamed", "", ""),
                resolve(full, charge("put", "unrelated")));
    }
}
