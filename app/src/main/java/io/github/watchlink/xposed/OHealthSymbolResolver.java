package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import java.io.BufferedInputStream;
import java.util.*;
import java.util.zip.ZipFile;

/** 6.11.11: SleepSignsCard and SleepDayViewPageCard tags plus the exact bean callback shape. */
final class OHealthSymbolResolver {
    static Map<String,String> resolve(ApkSymbolCache cache,String... sources) throws Exception {
        String fp=ApkSymbolCache.fingerprint("ohealth-sleep-ui-v4",sources);
        Map<String,String> cached=cache==null?Map.of():cache.read(fp);
        if(cached.keySet().containsAll(List.of("SleepSignsCard","SleepDayViewPageCard","UiAccount"))) return cached;
        Map<String,Set<String>> candidates=new HashMap<>();
        for(String tag:List.of("SleepSignsCard","SleepDayViewPageCard","UiAccount")) candidates.put(tag,new HashSet<>());
        candidates.put("HrvRepository",new HashSet<>());
        candidates.put("WristTemperatureCard",new HashSet<>());
        for(String source:sources) try(ZipFile zip=new ZipFile(source)) {
            var entries=zip.entries();
            while(entries.hasMoreElements()) {
                var e=entries.nextElement(); if(!e.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try(var in=new BufferedInputStream(zip.getInputStream(e))) {
                    for(var cls:DexBackedDexFile.fromInputStream(null,in).getClasses()) {
                        List<String> callbacks=new ArrayList<>(); Set<String> tags=new HashSet<>();
                        for(var m:cls.getMethods()) if(m.getImplementation()!=null && m.getParameterTypes().isEmpty() && (m.getAccessFlags()&8)!=0) {
                            for(var i:m.getImplementation().getInstructions()) if(i instanceof ReferenceInstruction ref && ref.getReference() instanceof MethodReference call
                                    && cls.getType().startsWith("Lcom/heytap/health/wallet/utils/") && call.getName().equals("getAccount")
                                    && !m.getReturnType().equals("V"))
                                candidates.get("UiAccount").add(cls.getType().substring(1,cls.getType().length()-1).replace('/','.')+"#"+m.getName());
                        }
                        for(var method:cls.getMethods()) {
                            if(method.getParameterTypes().stream().map(Object::toString).collect(java.util.stream.Collectors.toList()).equals(List.of("J","J","I","Lcom/heytap/health/hrv/hrv/util/HrvDataType;"))
                                    && method.getReturnType().equals("Lio/reactivex/rxjava3/core/Observable;"))
                                candidates.get("HrvRepository").add(cls.getType().substring(1,cls.getType().length()-1).replace('/','.')+"#"+method.getName());
                            if(method.getReturnType().equals("V") && method.getParameterTypes().size()==1
                                    && method.getParameterTypes().get(0).toString().equals("Lcom/heytap/health/sleep/bean/SleepDayBean;")) callbacks.add(method.getName());
                            if(method.getImplementation()!=null) for(var instruction:method.getImplementation().getInstructions())
                                if(instruction instanceof ReferenceInstruction ref && ref.getReference() instanceof StringReference str && candidates.containsKey(str.getString())) tags.add(str.getString());
                        }
                        Set<String> fields=new HashSet<>(); for(var field:cls.getFields())fields.add(field.getType());
                        if(tags.contains("WristTemperatureCard")&&fields.contains("Lcom/heytap/health/wrist_temperature/viewmodel/WristHistoryViewModel;")
                                &&fields.contains("Lcom/heytap/databaseengine/model/wristtemperature/WristTemperatureStat;"))
                            candidates.get("WristTemperatureCard").add(cls.getType().substring(1,cls.getType().length()-1).replace('/','.'));
                        if(callbacks.size()==1) for(String tag:tags) {
                            String anchor=tag.equals("SleepSignsCard")?"Lcom/heytap/health/sleep/day/viewmodel/SignsViewModel;":"Lcom/heytap/health/sleep/day/view/SleepDayViewPage2;";
                            if(fields.contains(anchor)) candidates.get(tag).add(cls.getType().substring(1,cls.getType().length()-1).replace('/','.')+"#"+callbacks.get(0));
                        }
                    }
                }
            }
        }
        Map<String,String> result=new HashMap<>();
        for(var e:candidates.entrySet()) if(e.getValue().size()==1) result.put(e.getKey(),e.getValue().iterator().next());
        if(!result.keySet().containsAll(List.of("SleepSignsCard","SleepDayViewPageCard","UiAccount"))) throw new IllegalStateException("OPPO_SLEEP_UI_SYMBOLS_UNAVAILABLE "+candidates);
        if(cache!=null)cache.write(fp,result); return result;
    }
    private OHealthSymbolResolver() {}
}
