package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.immutable.*;
import com.android.tools.smali.dexlib2.immutable.instruction.*;
import com.android.tools.smali.dexlib2.immutable.reference.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class HealthPhonePromptSymbolsTest {
    private static Map<String,Set<String>> empty(Set<String> keys) {
        Map<String,Set<String>> result=new HashMap<>();keys.forEach(k->result.put(k,new HashSet<>()));return result;
    }
    private static ImmutableMethod method(String owner,String name,String returns,int flags,List<String> args,List<Instruction> code) {
        return new ImmutableMethod(owner,name,args.stream().map(t->new ImmutableMethodParameter(t,Set.of(),null)).toList(),
                returns,flags,Set.of(),Set.of(),new ImmutableMethodImplementation(8,code,List.of(),List.of()));
    }
    private static ImmutableClassDef cls(String type,String parent,ImmutableMethod...methods) {
        return new ImmutableClassDef(type,1,parent,List.of(),null,Set.of(),List.of(),List.of(methods));
    }
    private static Instruction string(String value) {
        return new ImmutableInstruction21c(Opcode.CONST_STRING,0,new ImmutableStringReference(value));
    }
    private static Instruction field(String value) {
        return new ImmutableInstruction21c(Opcode.SGET,0,new ImmutableFieldReference("Lcom/huawei/ui/homehealth/R$string;",value,"I"));
    }
    @Test public void stepPromptsSurviveRenamingButDoNotMatchManualSettings() {
        List<Instruction> code=List.of(field("step_message_switch_dialog"),field("IDS_steps_third_message_switch"),
                new ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL,1,0,0,0,0,0,new ImmutableMethodReference("Landroid/app/Dialog;","show",List.of(),"V")));
        String type="Lfuture/RenamedHomeCard;";
        var candidate=method(type,"renamedPrompt","V",2,List.of(),code);
        var matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Lcom/huawei/health/health/utils/functionsetcard/AbstractBaseCardData;",candidate),matches);
        assertEquals(Set.of("future.RenamedHomeCard#renamedPrompt"),matches.get("StepPrompts"));
        matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Landroid/app/Activity;",candidate),matches);
        assertTrue(matches.get("StepPrompts").isEmpty());
    }
    @Test public void noticePromptRequiresTheVerifiedDialogFactoryCall() {
        String type="Lcom/huawei/health/MainActivity;";
        var factory=method(type,"renamedFactory","Lcom/huawei/ui/commonui/dialog/CustomTextAlertDialog;",2,List.of(),
                List.of(field("IDS_hwh_agreement_ove_msg"),field("IDS_hw_me_settings_message_noticebar")));
        var call=new ImmutableInstruction35c(Opcode.INVOKE_DIRECT,1,0,0,0,0,0,
                new ImmutableMethodReference(type,"renamedFactory",List.of(),factory.getReturnType()));
        var caller=method(type,"renamedCaller","V",2,List.of("Z"),List.of(string("showOverseaOperationDialog minutes = "),call));
        var matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Landroid/app/Activity;",factory,caller),matches);
        assertEquals(Set.of("com.huawei.health.MainActivity#renamedCaller"),matches.get("NoticePrompt"));
        matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Landroid/app/Activity;",caller),matches);
        assertTrue(matches.get("NoticePrompt").isEmpty());
    }
    @Test public void bindingPromptRequiresCallbackAndSpecificSwitch() {
        String type="Lfuture/BindingHelper;";
        List<Instruction> code=List.of(string("chooseShowOpenNoticeBarMsgSwitchDialog, switchStatus = "),string("health_msg_switch_noticebar"),string("switch isn't close"));
        var matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Ljava/lang/Object;",method(type,"renamed","V",1,
                List.of("Landroid/content/Context;","Lcom/huawei/hwbasemgr/IBaseResponseCallback;"),code)),matches);
        assertEquals(Set.of("future.BindingHelper#renamed"),matches.get("BindNoticePrompt"));
        matches=empty(HealthPromptSymbolResolver.KEYS);
        HealthPromptSymbolResolver.collect(cls(type,"Ljava/lang/Object;",method(type,"renamed","V",1,List.of("Landroid/content/Context;"),code)),matches);
        assertTrue(matches.get("BindNoticePrompt").isEmpty());
    }
    @Test public void phoneHistoryNeedsStaticVoidShapeAndBothAnchors() {
        String type="Lfuture/PhoneHistory;";
        var matches=empty(OHealthPhoneSymbols.KEYS);
        OHealthPhoneSymbols.collect(cls(type,"Ljava/lang/Object;",method(type,"renamed","V",9,List.of(),
                List.of(string("ExtendStepCounterUtil"),string("getHistoryData enter ")))),matches);
        assertEquals(Set.of("future.PhoneHistory#renamed"),matches.get("PhoneStepHistory"));
        matches=empty(OHealthPhoneSymbols.KEYS);
        OHealthPhoneSymbols.collect(cls(type,"Ljava/lang/Object;",method(type,"renamed","V",1,List.of(),
                List.of(string("ExtendStepCounterUtil"),string("getHistoryData enter ")))),matches);
        assertTrue(matches.get("PhoneStepHistory").isEmpty());
        OHealthPhoneSymbols.collect(cls(type,"Ljava/lang/Object;",method(type,"renamed","V",9,List.of(),
                List.of(string("getHistoryData enter ")))),matches);
        assertTrue(matches.get("PhoneStepHistory").isEmpty());
    }
}
