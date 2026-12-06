package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.util.*;

/** OHealth 6.11.11 ECG presentation anchors, independent of short R8 names. */
final class OHealthEcgSymbols {
    static final Set<String> KEYS=Set.of("EcgHomeCard","EcgRecordRow","EcgRecordsHeader","EcgExpertHeader","EcgServiceBind");
    static void collect(ClassDef cls,Map<String,Set<String>> candidates) {
        if(!cls.getType().startsWith("Lcom/heytap/health/operation/ecg/")&&!cls.getType().startsWith("Lcom/heytap/health/main/card/"))return;
        String name=cls.getType().substring(1,cls.getType().length()-1).replace('/','.');
        Set<String> strings=new HashSet<>(),fields=new HashSet<>();
        for(var f:cls.getFields())if((f.getAccessFlags()&8)==0)fields.add(f.getType());
        for(var m:cls.getMethods())if(m.getImplementation()!=null){
            Set<String> literals=new HashSet<>(),layouts=new HashSet<>();
            for(var ins:m.getImplementation().getInstructions())if(ins instanceof ReferenceInstruction ref){
                if(ref.getReference() instanceof StringReference s)literals.add(s.getString());
                if(ref.getReference() instanceof FieldReference f&&f.getDefiningClass().equals("Lcom/heytap/health/operation/R$layout;"))layouts.add(f.getName());
            }
            strings.addAll(literals);
            if(cls.getType().startsWith("Lcom/heytap/health/operation/ecg/data/")&&m.getName().equals("bindLayout")&&m.getReturnType().equals("I")&&m.getParameterTypes().isEmpty()){
                for(var entry:Map.of("item_ecg_record_simp_msg","EcgRecordRow","item_ecg_records_head","EcgRecordsHeader","item_ecg_expert_head_layout","EcgExpertHeader").entrySet())
                    if(layouts.contains(entry.getKey()))candidates.get(entry.getValue()).add(name);
            }
            if(cls.getType().equals("Lcom/heytap/health/operation/ecg/weiget/EcgServiceLayout;")&&(m.getAccessFlags()&8)==0&&m.getReturnType().equals("V")
                    &&m.getParameterTypes().equals(List.of("Lcom/heytap/databaseengine/model/ECGRecord;"))&&literals.contains("EcgServiceLayout > bindEcgRecord"))
                candidates.get("EcgServiceBind").add(name+"#"+m.getName());
        }
        if(cls.getType().startsWith("Lcom/heytap/health/main/card/")&&strings.contains("ECGCard")
                &&fields.contains("Lcom/heytap/health/healthecg/viewModel/ECGCardViewModel;")&&fields.contains("Lcom/heytap/databaseengine/model/ECGRecord;"))
            candidates.get("EcgHomeCard").add(name);
    }
    private OHealthEcgSymbols(){}
}
