package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import com.android.tools.smali.dexlib2.util.InstructionOffsetMap;
import java.util.ArrayList;
import java.util.List;

/** Identifies the Clock's own eligibility decision on the current schedule and its parent alarm. */
final class ClockSnoozePredicate {
    private static final String MANAGER = "L" + ClockSymbolResolver.STATE_MANAGER.replace('.', '/') + ";";

    static String resolve(ClassDef occurrence, String model, FieldReference usedCount, String countReader,
                          ClassDef service) {
        try {
            return find(occurrence, model, usedCount, countReader, service);
        } catch (RuntimeException | LinkageError unreadable) {
            // An unrecognized optional action must not interrupt the rest of Clock discovery.
            return null;
        }
    }

    private static String find(ClassDef occurrence, String model, FieldReference usedCount, String countReader,
                               ClassDef service) {
        String match = null;
        for (Method m : occurrence.getVirtualMethods()) {
            if (!AccessFlags.PUBLIC.isSet(m.getAccessFlags()) || AccessFlags.STATIC.isSet(m.getAccessFlags())
                    || AccessFlags.SYNTHETIC.isSet(m.getAccessFlags()) || AccessFlags.BRIDGE.isSet(m.getAccessFlags())
                    || !m.getParameterTypes().equals(List.of(model)) || !"Z".equals(m.getReturnType())
                    || m.getImplementation() == null) continue;
            if (writesAlarm(m, model)) continue;
            if (!comparesUsedCount(m, model, usedCount, countReader) && !serviceChoosesSnooze(service, m)) continue;
            if (match != null) return null;
            match = m.getName();
        }
        return match;
    }

    private static boolean writesAlarm(Method method, String model) {
        for (Instruction op : method.getImplementation().getInstructions()) {
            if (ref(op) instanceof FieldReference f && !op.getOpcode().setsRegister()
                    && (method.getDefiningClass().equals(f.getDefiningClass()) || model.equals(f.getDefiningClass()))) return true;
            if (ref(op) instanceof MethodReference m && MANAGER.equals(m.getDefiningClass())
                    && m.getParameterTypes().equals(List.of("Landroid/content/Context;", method.getDefiningClass()))
                    && "V".equals(m.getReturnType())) return true;
        }
        return false;
    }

    private static boolean comparesUsedCount(Method m, String model, FieldReference usedCount, String countReader) {
        List<Instruction> code = instructions(m);
        int self = m.getImplementation().getRegisterCount() - 2;
        for (int i = 2; i + 1 < code.size(); i++) {
            if (code.get(i).getOpcode() != Opcode.IF_GE) continue;
            var cmp = (TwoRegisterInstruction) code.get(i);
            int used = cmp.getRegisterA(), limit = cmp.getRegisterB();
            int usedAt = writer(code, i, used), limitAt = writer(code, i, limit);
            if (usedAt < 0 || limitAt < 0) continue;
            Instruction read = code.get(usedAt);
            boolean fromField = read.getOpcode() == Opcode.IGET && usedCount.equals(ref(read))
                    && ((TwoRegisterInstruction) read).getRegisterB() == self;
            boolean fromGetter = countReader != null && read.getOpcode() == Opcode.MOVE_RESULT && usedAt > 0
                    && getter(code.get(usedAt - 1), self, m.getDefiningClass(), countReader);
            if (!fromField && !fromGetter) continue;

            Instruction minus = code.get(limitAt);
            int configured;
            if (minus.getOpcode() == Opcode.SUB_INT_2ADDR && minus instanceof TwoRegisterInstruction sub
                    && constant(code, limitAt, sub.getRegisterB(), 1)) configured = limit;
            else if (minus.getOpcode() == Opcode.ADD_INT_LIT8 && minus instanceof NarrowLiteralInstruction add
                    && add.getNarrowLiteral() == -1) configured = ((TwoRegisterInstruction) minus).getRegisterB();
            else continue;
            int source = writer(code, limitAt, configured);
            if (source < 0) continue;
            Instruction load = code.get(source);
            boolean modelField = load.getOpcode() == Opcode.IGET && ref(load) instanceof FieldReference f
                    && "I".equals(f.getType()) && model.equals(f.getDefiningClass())
                    && ((TwoRegisterInstruction) load).getRegisterB() == self + 1;
            boolean modelGetter = load.getOpcode() == Opcode.MOVE_RESULT && source > 0
                    && getter(code.get(source - 1), self + 1, model, null);
            if ((modelField || modelGetter) && returns(code, i + 1, 1) && returns(code, target(code, i), 0)) return true;
        }
        return false;
    }

    // A delegated predicate can also be identified at the service's actual snooze/dismiss branch.
    private static boolean serviceChoosesSnooze(ClassDef service, Method predicate) {
        for (Method m : service.getMethods()) {
            if (m.getImplementation() == null) continue;
            List<Instruction> code = instructions(m);
            for (int i = 0; i + 3 < code.size(); i++) {
                if (!isVirtual(code.get(i)) || !predicate.equals(ref(code.get(i)))
                        || code.get(i + 1).getOpcode() != Opcode.MOVE_RESULT) continue;
                int result = ((OneRegisterInstruction) code.get(i + 1)).getRegisterA();
                int test = i + 2;
                while (test < code.size() && ref(code.get(test)) instanceof StringReference
                        && ((OneRegisterInstruction) code.get(test)).getRegisterA() != result) test++;
                if (test + 1 >= code.size()) continue;
                Opcode op = code.get(test).getOpcode();
                if ((op != Opcode.IF_EQZ && op != Opcode.IF_NEZ)
                        || ((OneRegisterInstruction) code.get(test)).getRegisterA() != result) continue;
                int jump = target(code, test);
                int yes = op == Opcode.IF_EQZ ? test + 1 : jump;
                int no = op == Opcode.IF_EQZ ? jump : test + 1;
                MethodReference snooze = markedTransition(code, yes, "startAlarm setSnoozeState", predicate);
                MethodReference dismiss = markedTransition(code, no, "startAlarm setDismissState", predicate);
                if (snooze != null && dismiss != null && !snooze.equals(dismiss)) return true;
            }
        }
        return false;
    }

    private static MethodReference markedTransition(List<Instruction> code, int at, String text, Method predicate) {
        if (!(ref(code.get(at)) instanceof StringReference s) || !text.equals(s.getString())) return null;
        // Only the straight-line arm entered by this branch can witness the Clock state change.
        for (int i = at + 1; i < code.size(); i++) {
            Instruction op = code.get(i);
            if (!op.getOpcode().canContinue() || op instanceof OffsetInstruction) break;
            if ((op.getOpcode() == Opcode.INVOKE_STATIC || op.getOpcode() == Opcode.INVOKE_STATIC_RANGE)
                    && ref(op) instanceof MethodReference target
                    && MANAGER.equals(target.getDefiningClass())
                    && "V".equals(target.getReturnType())
                    && target.getParameterTypes().equals(List.of("Landroid/content/Context;", predicate.getDefiningClass()))) {
                return target;
            }
        }
        return null;
    }

    private static boolean returns(List<Instruction> code, int at, int value) {
        if (code.get(at) instanceof NarrowLiteralInstruction && code.get(at).getOpcode().setsRegister()) at++;
        return at < code.size() && code.get(at).getOpcode() == Opcode.RETURN
                && constant(code, at, ((OneRegisterInstruction) code.get(at)).getRegisterA(), value);
    }

    private static boolean constant(List<Instruction> code, int before, int register, int value) {
        int at = writer(code, before, register);
        if (at < 0 || !(code.get(at) instanceof NarrowLiteralInstruction lit)) return false;
        Opcode op = code.get(at).getOpcode();
        return (op == Opcode.CONST_4 || op == Opcode.CONST_16 || op == Opcode.CONST) && lit.getNarrowLiteral() == value;
    }

    private static boolean getter(Instruction insn, int receiver, String owner, String name) {
        if (!isVirtual(insn) || !(ref(insn) instanceof MethodReference m) || !owner.equals(m.getDefiningClass())
                || (name != null && !name.equals(m.getName())) || !m.getParameterTypes().isEmpty()
                || !"I".equals(m.getReturnType())) return false;
        if (insn instanceof RegisterRangeInstruction range) return range.getStartRegister() == receiver;
        return insn instanceof FiveRegisterInstruction regs && regs.getRegisterC() == receiver;
    }

    private static boolean isVirtual(Instruction insn) {
        return insn.getOpcode() == Opcode.INVOKE_VIRTUAL || insn.getOpcode() == Opcode.INVOKE_VIRTUAL_RANGE;
    }

    private static int writer(List<Instruction> code, int before, int register) {
        for (int i = before - 1; i >= 0; i--) {
            Instruction insn = code.get(i);
            if (insn.getOpcode().setsRegister() && insn instanceof OneRegisterInstruction write
                    && (write.getRegisterA() == register
                    || (insn.getOpcode().setsWideRegister() && write.getRegisterA() + 1 == register))) return i;
        }
        return -1;
    }

    private static int target(List<Instruction> code, int branch) {
        var offsets = new InstructionOffsetMap(code);
        return offsets.getInstructionIndexAtCodeOffset(offsets.getInstructionCodeOffset(branch)
                + ((OffsetInstruction) code.get(branch)).getCodeOffset());
    }

    private static Reference ref(Instruction i) {
        return i instanceof ReferenceInstruction r ? r.getReference() : null;
    }

    private static List<Instruction> instructions(Method m) {
        List<Instruction> out = new ArrayList<>();
        m.getImplementation().getInstructions().forEach(out::add);
        return out;
    }

    private ClockSnoozePredicate() {}
}
