package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.Reference;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClockInlinedActionsTest {
    private static final String SERVICE = "Lcom/oplus/alarmclock/alert/AlarmService;";
    private static final String CONTEXT = "Landroid/content/Context;";

    @Test public void clock178ActionsOperateOnTheSameScheduleWithOppositeStopFlags() throws Exception {
        verifyReviewedActions(Clock178RingPathTest.clockApk(), "Lr7;", "Lh3;");
    }

    @Test public void clock179ActionsOperateOnTheSameScheduleWithOppositeStopFlags() throws Exception {
        verifyReviewedActions(Clock178RingPathTest.clock179Apk(), "Lt7;", "Li3;");
    }

    private static void verifyReviewedActions(File apk, String occurrence, String model) throws Exception {
        assertTrue(ClockInlinedActions.reviewedApk(new String[]{apk.getPath()}, occurrence));
        try (ZipFile archive = new ZipFile(apk)) {
            for (var entry : java.util.Collections.list(archive.entries())) {
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (var input = new BufferedInputStream(archive.getInputStream(entry))) {
                    var dex = DexBackedDexFile.fromInputStream(null, input);
                    for (ClassDef type : dex.getClasses()) {
                        if (!type.getType().equals("Lcom/oplus/alarmclock/alarmclock/AlarmStateManager;")) continue;
                        Method finish = ClockInlinedActions.transition(type, "A", occurrence);
                        Method snooze = ClockInlinedActions.transition(type, ClockInlinedActions.SNOOZE, occurrence);
                        Method dismiss = ClockInlinedActions.transition(type, ClockInlinedActions.DISMISS, occurrence);
                        assertNotNull(finish);
                        assertNotNull(snooze);
                        assertNotNull(dismiss);
                        assertTrue(verifiedDismiss(dismiss, finish, snooze));
                        var schedule = new ImmutableFieldReference(occurrence, "c", "J");
                        var snoozes = new ImmutableFieldReference(occurrence, "n", "I");
                        var state = new ImmutableFieldReference(occurrence, "o", "I");
                        var time = new ImmutableFieldReference(occurrence, "j", "J");
                        assertTrue(verifiedTransition(finish, schedule, snoozes, state, time, false));
                        assertTrue(verifiedTransition(snooze, schedule, snoozes, state, time, true));
                        assertOrdinarySnoozeLimit(dex, occurrence, model);
                        return;
                    }
                }
            }
        }
        fail("Missing native AlarmStateManager");
    }

    private static void assertOrdinarySnoozeLimit(DexBackedDexFile dex, String occurrence, String model) {
        var body = Clock178RingPathTest.body(dex, occurrence + "->f(" + model + ")Z");
        int limitIndex = Clock178RingPathTest.find(body, Opcode.IGET, model + "->I:I");
        int limit = ((TwoRegisterInstruction) body.get(limitIndex)).getRegisterA();
        int switchIndex = Clock178RingPathTest.find(body, Opcode.IGET, model + "->t:I");
        int enabled = ((TwoRegisterInstruction) body.get(switchIndex)).getRegisterA();
        int tail = body.size() - 6;
        assertTrue(limitIndex < switchIndex && switchIndex < tail);

        // The disabled switch and the exhausted repeat counter both branch to the same false return.
        assertEquals(Opcode.IF_EQZ, body.get(tail).getOpcode());
        assertEquals(enabled, ((OneRegisterInstruction) body.get(tail)).getRegisterA());
        assertEquals(Opcode.IGET, body.get(tail + 1).getOpcode());
        assertEquals(occurrence + "->n:I", reference(body.get(tail + 1)).toString());
        int used = ((TwoRegisterInstruction) body.get(tail + 1)).getRegisterA();
        var decrement = (TwoRegisterInstruction) body.get(tail + 2);
        assertEquals(Opcode.SUB_INT_2ADDR, decrement.getOpcode());
        assertEquals(limit, decrement.getRegisterA());
        Clock178RingPathTest.assertConstant(body, tail + 2, decrement.getRegisterB(), 1);
        var exhausted = (TwoRegisterInstruction) body.get(tail + 3);
        assertEquals(Opcode.IF_GE, exhausted.getOpcode());
        assertEquals(used, exhausted.getRegisterA());
        assertEquals(limit, exhausted.getRegisterB());
        for (int branch : new int[]{tail, tail + 3}) {
            int distance = body.subList(branch, tail + 5).stream().mapToInt(Instruction::getCodeUnits).sum();
            assertEquals(distance, ((OffsetInstruction) body.get(branch)).getCodeOffset());
        }
        for (int index : new int[]{tail + 4, tail + 5}) {
            assertEquals(Opcode.RETURN, body.get(index).getOpcode());
            int result = ((OneRegisterInstruction) body.get(index)).getRegisterA();
            Clock178RingPathTest.assertConstant(body, index, result, index == tail + 4 ? 1 : 0);
        }
    }

    private static boolean verifiedDismiss(Method dismiss, Method finish, Method snooze) {
        boolean callsFinish = false, dismissBroadcast = false;
        for (Instruction instruction : dismiss.getImplementation().getInstructions()) {
            Reference ref = reference(instruction);
            if (ref instanceof StringReference s && "com.oplus.alarmclock.action.repeat_alarm_dismiss".equals(s.getString()))
                dismissBroadcast = true;
            if (finish.equals(ref) && instruction.getOpcode() == Opcode.INVOKE_STATIC
                    && instruction instanceof FiveRegisterInstruction call && call.getRegisterCount() == 2
                    && call.getRegisterC() == dismiss.getImplementation().getRegisterCount() - 2
                    && call.getRegisterD() == dismiss.getImplementation().getRegisterCount() - 1) callsFinish = true;
            if (snooze.equals(ref)) return false;
        }
        return callsFinish && dismissBroadcast;
    }

    private static boolean verifiedTransition(Method method, FieldReference schedule, FieldReference snoozes,
            FieldReference state, FieldReference time, boolean snooze) {
        List<Instruction> code = new ArrayList<>();
        method.getImplementation().getInstructions().forEach(code::add);
        int instance = method.getImplementation().getRegisterCount() - 1;
        int scheduleRegister = -1, stopCount = 0;
        boolean wroteCount = false, wroteState = false, wroteTime = false, snoozeBroadcast = false;
        for (int i = 0; i < code.size(); i++) {
            Instruction op = code.get(i);
            Reference ref = reference(op);
            if (op instanceof TwoRegisterInstruction regs && regs.getRegisterB() == instance) {
                if (op.getOpcode() == Opcode.IGET_WIDE && schedule.equals(ref)) scheduleRegister = regs.getRegisterA();
                if (op.getOpcode() == Opcode.IPUT && snoozes.equals(ref)) wroteCount = true;
                if (op.getOpcode() == Opcode.IPUT && state.equals(ref)) wroteState = true;
                if (op.getOpcode() == Opcode.IPUT_WIDE && time.equals(ref)) wroteTime = true;
            }
            if (ref instanceof StringReference s && "android.intent.action.SNOOZE_ALARM".equals(s.getString()))
                snoozeBroadcast = true;
            if (!(ref instanceof MethodReference target) || !SERVICE.equals(target.getDefiningClass())
                    || !"j".equals(target.getName())) continue;
            if (op.getOpcode() != Opcode.INVOKE_STATIC || !(op instanceof FiveRegisterInstruction call)
                    || !target.getParameterTypes().equals(List.of(CONTEXT, "J", "Z")) || !"V".equals(target.getReturnType())
                    || call.getRegisterCount() != 4 || call.getRegisterC() != instance - 1
                    || call.getRegisterD() != scheduleRegister || call.getRegisterE() != scheduleRegister + 1) return false;
            int flagAt = i - (snooze ? 5 : 1);
            if (flagAt < 0 || !(code.get(flagAt) instanceof NarrowLiteralInstruction flag)
                    || !(flag instanceof OneRegisterInstruction reg) || code.get(flagAt).getOpcode() != Opcode.CONST_4
                    || reg.getRegisterA() != call.getRegisterF() || flag.getNarrowLiteral() != (snooze ? 0 : 1)) return false;
            // The tested binary branches to or past the snooze stop call after loading false.
            if (snooze && (code.get(i - 4).getOpcode() != Opcode.IF_NEZ || code.get(i - 3).getOpcode() != Opcode.INVOKE_STATIC
                    || code.get(i - 2).getOpcode() != Opcode.MOVE_RESULT || code.get(i - 1).getOpcode() != Opcode.IF_NEZ))
                return false;
            stopCount++;
        }
        return stopCount == 1 && wroteCount == snooze && wroteState == snooze && wroteTime == snooze
                && snoozeBroadcast == snooze;
    }

    private static Reference reference(Instruction op) {
        return op instanceof ReferenceInstruction ref ? ref.getReference() : null;
    }

    @Test public void refusesUnknownOrAdditionalSources() {
        assertFalse(ClockInlinedActions.reviewedApk(new String[0], "Lr7;"));
        assertFalse(ClockInlinedActions.reviewedApk(new String[]{null}, "Lt7;"));
        assertFalse(ClockInlinedActions.reviewedApk(new String[]{"base.apk", "split.apk"}, "Lt7;"));
    }

    @Test public void changed178ApkWithIdenticalDexKeepsForwardRingingOnly() throws Exception {
        verifyChangedApk(Clock178RingPathTest.clockApk(), "r7");
    }

    @Test public void changed179ApkWithIdenticalDexKeepsForwardRingingOnly() throws Exception {
        verifyChangedApk(Clock178RingPathTest.clock179Apk(), "t7");
    }

    private static void verifyChangedApk(File apk, String occurrence) throws Exception {
        Path copy = Files.createTempFile("watchlink-clock-other-build-", ".apk");
        try {
            Files.copy(apk.toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
            // Change only the first ZIP local header's timestamp; size and all DEX bytes stay identical.
            try (RandomAccessFile archive = new RandomAccessFile(copy.toFile(), "rw")) {
                archive.seek(10);
                int time = archive.readUnsignedByte();
                archive.seek(10);
                archive.writeByte(time ^ 1);
            }
            var resolved = ClockSymbolResolver.scanApk(copy.toString());
            assertNotNull(resolved);
            assertEquals(occurrence, resolved.occurrenceClass());
            assertFalse(resolved.actionContractVerified());
            assertTrue(resolved.dismissMethod().isEmpty());
            assertTrue(resolved.snoozeMethod().isEmpty());
        } finally {
            Files.deleteIfExists(copy);
        }
    }
}
