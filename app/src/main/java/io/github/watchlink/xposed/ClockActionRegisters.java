package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload;
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.util.InstructionOffsetMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Values used to establish the target and arguments of a Clock action across normal control flow. */
final class ClockActionRegisters {
    enum Value { UNKNOWN, CONTEXT, INSTANCE, ID, ID_HIGH, ZERO, ONE, COUNT, NEXT_COUNT, TIME, TIME_HIGH }

    final List<Instruction> code = new ArrayList<>();
    private final Value[][] before;
    private final ArrayDeque<Integer> work = new ArrayDeque<>();
    private final FieldReference schedule, count;
    private final String scheduleGetter, countGetter;

    ClockActionRegisters(MethodImplementation body, FieldReference schedule, FieldReference count, String scheduleGetter, String countGetter) {
        this.schedule = schedule;
        this.count = count;
        this.scheduleGetter = scheduleGetter;
        this.countGetter = countGetter;
        body.getInstructions().forEach(code::add);
        int registers = body.getRegisterCount();
        // Limit memory retained for one optional analysis in the host process.
        if ((long) code.size() * (registers + 1) > 1_000_000L) throw new IllegalArgumentException("Clock method too large");
        var offsets = new InstructionOffsetMap(code);
        before = new Value[code.size()][];
        // The extra slot holds the preceding invocation's result for move-result or move-result-wide.
        Value[] unknown = new Value[registers + 1];
        Arrays.fill(unknown, Value.UNKNOWN);
        Value[] entry = unknown.clone();
        entry[registers - 2] = Value.CONTEXT;
        entry[registers - 1] = Value.INSTANCE;
        merge(0, entry);
        for (var block : body.getTryBlocks()) {
            for (var handler : block.getExceptionHandlers()) merge(offsets.getInstructionIndexAtCodeOffset(handler.getHandlerCodeAddress()), unknown);
        }
        while (!work.isEmpty()) {
            int index = work.removeFirst();
            Instruction op = code.get(index);
            Value[] after = transfer(index, op);
            if (op.getOpcode().canContinue() && index + 1 < code.size()) merge(index + 1, after);
            if (op instanceof OffsetInstruction jump && op.getOpcode() != Opcode.FILL_ARRAY_DATA) {
                int offset = offsets.getInstructionCodeOffset(index);
                int target = offsets.getInstructionIndexAtCodeOffset(offset + jump.getCodeOffset());
                if (op.getOpcode() == Opcode.PACKED_SWITCH || op.getOpcode() == Opcode.SPARSE_SWITCH) {
                    SwitchPayload choices = (SwitchPayload) code.get(target);
                    for (var choice : choices.getSwitchElements()) merge(offsets.getInstructionIndexAtCodeOffset(offset + choice.getOffset()), after);
                } else {
                    merge(target, after);
                }
            }
        }
    }

    boolean reachable(int index) { return before[index] != null; }
    Value value(int index, int register) {
        return register < 0 || register >= before[index].length - 1 ? Value.UNKNOWN : before[index][register];
    }

    // A value is proven only when every incoming path agrees. Exception handlers start with no evidence.
    private void merge(int index, Value[] incoming) {
        Value[] current = before[index];
        if (current == null) {
            before[index] = incoming.clone();
            work.addLast(index);
            return;
        }
        boolean changed = false;
        for (int r = 0; r < current.length; r++) {
            if (current[r] != incoming[r] && current[r] != Value.UNKNOWN) {
                current[r] = Value.UNKNOWN;
                changed = true;
            }
        }
        if (changed) work.addLast(index);
    }

    private Value[] transfer(int index, Instruction op) {
        Value[] input = before[index], out = input.clone();
        int result = out.length - 1;
        out[result] = Value.UNKNOWN;
        Object ref = op instanceof ReferenceInstruction reference ? reference.getReference() : null;
        if (ref instanceof MethodReference call && isVirtual(op)
                && call.getParameterTypes().isEmpty()) {
            if (call.getDefiningClass().equals(schedule.getDefiningClass())
                    && value(index, ClockSymbolResolver.argument(op, 0)) == Value.INSTANCE) {
                if (call.getName().equals(scheduleGetter) && "J".equals(call.getReturnType())) out[result] = Value.ID;
                if (call.getName().equals(countGetter) && "I".equals(call.getReturnType())) out[result] = Value.COUNT;
            } else if ("Ljava/util/Calendar;".equals(call.getDefiningClass())
                    && "getTimeInMillis".equals(call.getName()) && "J".equals(call.getReturnType())) {
                out[result] = Value.TIME;
            }
        }
        if (!op.getOpcode().setsRegister() || op.getOpcode() == Opcode.CHECK_CAST
                || !(op instanceof OneRegisterInstruction writer)) return out;
        int dst = writer.getRegisterA();
        out[dst] = Value.UNKNOWN;
        if (op.getOpcode().setsWideRegister()) out[dst + 1] = Value.UNKNOWN;
        if (op.getOpcode() == Opcode.MOVE_RESULT_WIDE) {
            out[dst] = input[result];
            out[dst + 1] = switch (input[result]) {
                case ID -> Value.ID_HIGH;
                case TIME -> Value.TIME_HIGH;
                default -> Value.UNKNOWN;
            };
        } else if (op.getOpcode() == Opcode.MOVE_RESULT) {
            if (input[result] == Value.COUNT) out[dst] = Value.COUNT;
        } else if ((op.getOpcode() == Opcode.CONST_4 || op.getOpcode() == Opcode.CONST_16 || op.getOpcode() == Opcode.CONST)
                && op instanceof NarrowLiteralInstruction lit) {
            if (lit.getNarrowLiteral() == 0) out[dst] = Value.ZERO;
            if (lit.getNarrowLiteral() == 1) out[dst] = Value.ONE;
        } else if (op instanceof TwoRegisterInstruction regs) {
            int src = regs.getRegisterB();
            switch (op.getOpcode()) {
                case MOVE, MOVE_FROM16, MOVE_16, MOVE_OBJECT, MOVE_OBJECT_FROM16, MOVE_OBJECT_16 -> out[dst] = input[src];
                case MOVE_WIDE, MOVE_WIDE_FROM16, MOVE_WIDE_16 -> {
                    out[dst] = input[src];
                    out[dst + 1] = input[src + 1];
                }
                case IGET_WIDE -> {
                    if (input[src] == Value.INSTANCE && schedule.equals(ref)) {
                        out[dst] = Value.ID;
                        out[dst + 1] = Value.ID_HIGH;
                    }
                }
                case IGET -> {
                    if (input[src] == Value.INSTANCE && count.equals(ref)) out[dst] = Value.COUNT;
                }
                case ADD_INT_LIT8, ADD_INT_LIT16 -> {
                    if (input[src] == Value.COUNT && ((NarrowLiteralInstruction) op).getNarrowLiteral() == 1)
                        out[dst] = Value.NEXT_COUNT;
                }
                case ADD_INT, ADD_INT_2ADDR -> {
                    int other = op instanceof ThreeRegisterInstruction three ? three.getRegisterC() : dst;
                    if ((input[src] == Value.COUNT && input[other] == Value.ONE)
                            || (input[src] == Value.ONE && input[other] == Value.COUNT)) out[dst] = Value.NEXT_COUNT;
                }
                default -> { }
            }
        }
        return out;
    }

    static boolean isVirtual(Instruction op) {
        return op.getOpcode() == Opcode.INVOKE_VIRTUAL || op.getOpcode() == Opcode.INVOKE_VIRTUAL_RANGE;
    }
}
