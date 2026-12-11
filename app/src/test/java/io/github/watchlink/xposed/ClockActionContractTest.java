package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter;
import com.android.tools.smali.dexlib2.immutable.instruction.*;
import com.android.tools.smali.dexlib2.immutable.reference.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClockActionContractTest {
    private static final String MANAGER = "Lcom/oplus/alarmclock/alarmclock/AlarmStateManager;";
    private static final String SERVICE = "Lcom/oplus/alarmclock/alert/AlarmService;";
    private static final String CONTEXT = "Landroid/content/Context;";
    private static final String INSTANCE = "Lexample/Occurrence;";
    private static final String CALENDAR = "Ljava/util/Calendar;";
    private static final ImmutableFieldReference ID = new ImmutableFieldReference(INSTANCE, "row", "J");
    private static final ImmutableFieldReference COUNT = new ImmutableFieldReference(INSTANCE, "repeats", "I");
    private static final ImmutableFieldReference STATE = new ImmutableFieldReference(INSTANCE, "mode", "I");
    private static final ImmutableFieldReference TIME = new ImmutableFieldReference(INSTANCE, "next", "J");
    private static final ImmutableFieldReference OTHER = new ImmutableFieldReference(SERVICE, "otherInstance", INSTANCE);
    private static final ImmutableMethodReference STOP = new ImmutableMethodReference(
            SERVICE, "endAlert", List.of(CONTEXT, "J", "Z"), "V");
    // The last two registers hold the Context and the current ringing instance.
    private static final int REGISTERS = 11, CONTEXT_ARG = 9, RING_ARG = 10;

    @Test public void resolvesRenamedClassMethodsAndFieldsByBehavior() {
        var actions = resolve(finish(), snooze(), dismiss("stopNow", RING_ARG));
        assertNotNull(actions);
        assertEquals("stopNow", actions.dismiss());
        assertEquals("later", actions.snooze());
    }

    @Test public void resolvesLegacyScheduleGetterAndSnoozeSetters() {
        var finish = finishBody();
        var snooze = snoozeBody();
        var getter = new ImmutableMethodReference(INSTANCE, "rowId", List.of(), "J");
        for (var code : List.of(finish, snooze)) {
            code.set(0, new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 1, RING_ARG, 0, 0, 0, 0, getter));
            code.add(1, new ImmutableInstruction11x(Opcode.MOVE_RESULT_WIDE, 0));
        }
        for (int i = 0; i < snooze.size(); i++) {
            if (!(snooze.get(i) instanceof ImmutableInstruction22c access)) continue;
            if (access.getOpcode() == Opcode.IGET && access.getReference().equals(COUNT)) {
                var getCount = new ImmutableMethodReference(INSTANCE, "usedRepeats", List.of(), "I");
                snooze.set(i, new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 1, RING_ARG, 0, 0, 0, 0, getCount));
                snooze.add(++i, new ImmutableInstruction11x(Opcode.MOVE_RESULT, access.getRegisterA()));
            } else if (access.getOpcode() == Opcode.IPUT) {
                String setterName = access.getReference().equals(COUNT) ? "setRepeats" : "setMode";
                var setter = new ImmutableMethodReference(INSTANCE, setterName, List.of("I"), "V");
                snooze.set(i, new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 2, RING_ARG,
                        access.getRegisterA(), 0, 0, 0, setter));
            } else if (access.getOpcode() == Opcode.IPUT_WIDE && access.getReference().equals(TIME)) {
                var setter = new ImmutableMethodReference(INSTANCE, "setNext", List.of("J"), "V");
                int value = access.getRegisterA();
                snooze.set(i, new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 3, RING_ARG,
                        value, value + 1, 0, 0, setter));
            }
        }
        var actions = resolve("rowId", "usedRepeats", "setRepeats", "setMode", "setNext", method("finishCurrent", finish),
                method("later", snooze), dismiss("stopNow", RING_ARG));
        assertNotNull(actions);
        assertEquals("stopNow", actions.dismiss());
        assertEquals("later", actions.snooze());
        // The right setter name alone must not authorize a different state transition.
        for (int i = 0; i < snooze.size(); i++) {
            if (snooze.get(i) instanceof ImmutableInstruction11n constant && constant.getNarrowLiteral() == 1) {
                snooze.set(i, new ImmutableInstruction11n(Opcode.CONST_4, constant.getRegisterA(), 0));
            }
        }
        assertNull(resolve("rowId", "usedRepeats", "setRepeats", "setMode", "setNext",
                method("finishCurrent", finish), method("later", snooze), dismiss("stopNow", RING_ARG)));
    }

    @Test public void resolvesRangeStopAndRequiresItsActualFlagRegister() {
        var finish = new ArrayList<Instruction>(List.of(
                new ImmutableInstruction12x(Opcode.MOVE_OBJECT, 3, CONTEXT_ARG),
                new ImmutableInstruction22c(Opcode.IGET_WIDE, 4, RING_ARG, ID),
                new ImmutableInstruction11n(Opcode.CONST_4, 6, 1),
                new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 3, 4, STOP),
                new ImmutableInstruction10x(Opcode.RETURN_VOID)));
        assertNotNull(resolve(method("finishCurrent", finish), snooze(), dismiss("stopNow", RING_ARG)));
        finish.set(2, new ImmutableInstruction11n(Opcode.CONST_4, 7, 1));
        assertNull(resolve(method("finishCurrent", finish), snooze(), dismiss("stopNow", RING_ARG)));
    }

    @Test public void rejectsWrongStopFlagScheduleFieldAndReceiver() {
        assertNull(resolve(finish(new ImmutableInstruction11n(Opcode.CONST_4, 2, 0)),
                snooze(), dismiss("stopNow", RING_ARG)));
        assertNull(resolve(finish(new ImmutableInstruction22c(Opcode.IGET, 2, RING_ARG, STATE)),
                snooze(), dismiss("stopNow", RING_ARG)));
        for (var wrongId : List.of(new ImmutableInstruction22c(Opcode.IGET_WIDE, 0, RING_ARG, TIME),
                new ImmutableInstruction22c(Opcode.IGET_WIDE, 0, 8, ID))) {
            var body = finishBody();
            body.set(0, wrongId);
            body.add(0, new ImmutableInstruction21c(Opcode.SGET_OBJECT, 8, OTHER));
            assertNull(resolve(method("finishCurrent", body), snooze(), dismiss("stopNow", RING_ARG)));
        }
    }

    @Test public void rejectsAPathThatSkipsTheVerifiedStopFlag() {
        // If the jump is taken, the stop call receives 0; fallthrough supplies 1.
        assertNull(resolve(finish(new ImmutableInstruction11n(Opcode.CONST_4, 2, 0),
                new ImmutableInstruction22c(Opcode.IGET, 7, RING_ARG, STATE),
                new ImmutableInstruction21t(Opcode.IF_EQZ, 7, 3),
                new ImmutableInstruction11n(Opcode.CONST_4, 2, 1)), snooze(), dismiss("stopNow", RING_ARG)));
    }

    @Test public void rejectsAWrongWrapperInstanceOrTwoEquivalentDismissMethods() {
        assertNull(resolve(finish(), snooze(), dismiss("stopNow", 8)));
        assertNull(resolve(finish(), snooze(), dismiss("one", RING_ARG), dismiss("two", RING_ARG)));
    }

    private static ClockSymbolResolver.ActionMethods resolve(Method... methods) {
        return resolve("field:" + ID.getName(), "field:" + COUNT.getName(), null, null, null, methods);
    }

    private static ClockSymbolResolver.ActionMethods resolve(String idGetter, String countGetter,
            String setCount, String setState, String setTime, Method... methods) {
        var manager = new ImmutableClassDef(MANAGER, 1, "Ljava/lang/Object;", List.of(), null,
                List.of(), List.of(), List.of(methods));
        return ClockSymbolResolver.findVerifiedActions(manager, INSTANCE, STOP.getName(), ID, COUNT, STATE, TIME,
                idGetter, countGetter, setCount, setState, setTime);
    }

    private static Method finish() { return method("finishCurrent", finishBody()); }

    private static List<Instruction> finishBody() {
        return new ArrayList<>(List.of(new ImmutableInstruction22c(Opcode.IGET_WIDE, 0, RING_ARG, ID),
                new ImmutableInstruction11n(Opcode.CONST_4, 2, 1), stop(), new ImmutableInstruction10x(Opcode.RETURN_VOID)));
    }

    private static Method finish(Instruction... flagInstructions) {
        var body = finishBody();
        body.remove(1);
        body.addAll(1, Arrays.asList(flagInstructions));
        return method("finishCurrent", body);
    }

    private static Method snooze() { return method("later", snoozeBody()); }

    private static List<Instruction> snoozeBody() {
        var calendar = new ImmutableMethodReference(CALENDAR, "getInstance", List.of(), CALENDAR);
        var millis = new ImmutableMethodReference(CALENDAR, "getTimeInMillis", List.of(), "J");
        return new ArrayList<>(List.of(
                new ImmutableInstruction22c(Opcode.IGET_WIDE, 0, RING_ARG, ID),
                new ImmutableInstruction11n(Opcode.CONST_4, 2, 0), stop(),
                new ImmutableInstruction22c(Opcode.IGET, 3, RING_ARG, COUNT),
                new ImmutableInstruction22b(Opcode.ADD_INT_LIT8, 3, 3, 1),
                new ImmutableInstruction22c(Opcode.IPUT, 3, RING_ARG, COUNT),
                new ImmutableInstruction11n(Opcode.CONST_4, 2, 1),
                new ImmutableInstruction22c(Opcode.IPUT, 2, RING_ARG, STATE),
                new ImmutableInstruction35c(Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0, calendar),
                new ImmutableInstruction11x(Opcode.MOVE_RESULT_OBJECT, 6),
                new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 1, 6, 0, 0, 0, 0, millis),
                new ImmutableInstruction11x(Opcode.MOVE_RESULT_WIDE, 4),
                new ImmutableInstruction22c(Opcode.IPUT_WIDE, 4, RING_ARG, TIME),
                new ImmutableInstruction21c(Opcode.CONST_STRING, 7,
                        new ImmutableStringReference("android.intent.action.SNOOZE_ALARM")),
                new ImmutableInstruction10x(Opcode.RETURN_VOID)));
    }

    private static ImmutableInstruction35c stop() {
        return new ImmutableInstruction35c(Opcode.INVOKE_STATIC, 4, CONTEXT_ARG, 0, 1, 2, 0, STOP);
    }

    private static Method dismiss(String name, int receiver) {
        var finish = new ImmutableMethodReference(MANAGER, "finishCurrent", List.of(CONTEXT, INSTANCE), "V");
        return method(name, List.of(
                new ImmutableInstruction21c(Opcode.SGET_OBJECT, 8, OTHER),
                new ImmutableInstruction35c(Opcode.INVOKE_STATIC, 2, CONTEXT_ARG, receiver, 0, 0, 0, finish),
                new ImmutableInstruction21c(Opcode.CONST_STRING, 7,
                        new ImmutableStringReference("com.oplus.alarmclock.action.repeat_alarm_dismiss")),
                new ImmutableInstruction10x(Opcode.RETURN_VOID)));
    }

    private static Method method(String name, List<? extends Instruction> code) {
        var parameters = List.of(new ImmutableMethodParameter(CONTEXT, Set.of(), null),
                new ImmutableMethodParameter(INSTANCE, Set.of(), null));
        return new ImmutableMethod(MANAGER, name, parameters, "V", 9, Set.of(), Set.of(),
                new ImmutableMethodImplementation(REGISTERS, code, List.of(), List.of()));
    }
}
