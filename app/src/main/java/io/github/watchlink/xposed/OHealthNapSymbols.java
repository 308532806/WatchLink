package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.*;
import java.io.BufferedInputStream;
import java.util.*;
import java.util.zip.ZipFile;

/** SleepSegmentedCard/SleepFrgBean contracts verified in OHealth 6.11.11, including obfuscation. */
final class OHealthNapSymbols {
    static final String ADAPTER="com.heytap.health.sleep.adapter.SleepAnalyzeAdapter";
    private static final String ADAPTER_TYPE="L"+ADAPTER.replace('.','/')+";";
    private static final String DAY="Lcom/heytap/health/sleep/bean/SleepDayBean;";
    static Map<String,String> resolve(ApkSymbolCache cache,String[] paths) {
        String fingerprint=ApkSymbolCache.fingerprint("nap-v1",paths);
        var saved=cache.read(fingerprint);if(saved.size()==7)return saved;
        var found=scan(paths);if(!found.isEmpty())cache.write(fingerprint,found);return found;
    }
    static Map<String,String> scan(String... paths) {
        List<Map<String,String>> cards=new ArrayList<>(),beans=new ArrayList<>();
        try {
            for(String path:paths)try(ZipFile zip=new ZipFile(path)) {
                var entries=zip.entries();while(entries.hasMoreElements()) {
                    var entry=entries.nextElement();if(!entry.getName().matches("classes[0-9]*\\.dex"))continue;
                    try(var in=new BufferedInputStream(zip.getInputStream(entry))) {
                        for(var cls:DexBackedDexFile.fromInputStream(null,in).getClasses()) {
                            Map<String,String> bean=new HashMap<>();boolean constructor=false,anchor=false;
                            for(Method m:cls.getMethods()) {
                                if(m.getImplementation()==null)continue;
                                Set<String> calls=new HashSet<>();Set<String> adapter=new HashSet<>(),visible=new HashSet<>(),style=new HashSet<>();
                                boolean total=false;
                                for(var instruction:m.getImplementation().getInstructions())if(instruction instanceof ReferenceInstruction ref) {
                                    if(ref.getReference() instanceof StringReference s) {
                                        if(s.getString().equals("SleepFrgBean{date="))anchor=true;
                                        total=s.getString().equals("totalSleepTime=");
                                    }else if(ref.getReference() instanceof FieldReference f) {
                                        if(total&&f.getDefiningClass().equals(cls.getType())&&f.getType().equals("I")){bean.put("total",f.getName());total=false;}
                                        if(instruction.getOpcode()==Opcode.IGET_OBJECT&&f.getType().equals(ADAPTER_TYPE))adapter.add(f.getName());
                                        if(instruction.getOpcode()==Opcode.IPUT_BOOLEAN)visible.add(name(f.getDefiningClass())+"#"+f.getName());
                                    }else if(ref.getReference() instanceof MethodReference call) {
                                        calls.add(call.getName());
                                        if(call.getParameterTypes().isEmpty()&&call.getReturnType().equals("V"))style.add(name(call.getDefiningClass())+"#"+call.getName());
                                    }
                                }
                                if(m.getName().equals("<init>")&&m.getParameterTypes().equals(List.of("J","Ljava/util/ArrayList;")))constructor=true;
                                if(m.getParameterTypes().isEmpty()&&m.getReturnType().equals("J")&&calls.contains("getTimestamp"))
                                    bean.put(calls.contains("getDuration")?"end":"start",m.getName());
                                if(m.getParameterTypes().equals(List.of(DAY))&&m.getReturnType().equals("V")
                                        &&calls.containsAll(Set.of("getSleepFrgBeanList","getSleepFrgBeanList2"))&&adapter.size()==1&&visible.size()==1) {
                                    String field=visible.iterator().next(),owner=field.split("#")[0];style.removeIf(s->!s.startsWith(owner+"#"));
                                    if(style.size()==1)cards.add(Map.of("callback",name(cls.getType())+"#"+m.getName(),"adapter",adapter.iterator().next(),"visible",field,"style",style.iterator().next()));
                                }
                            }
                            if(anchor&&constructor&&bean.size()==3) {
                                // Fold model type into each member so cached results remain self describing.
                                bean.replaceAll((k,v)->name(cls.getType())+"#"+v);beans.add(bean);
                            }
                        }
                    }
                }
            }
        }catch(Exception unavailable){return Map.of();}
        if(cards.size()!=1||beans.size()!=1)return Map.of();
        Map<String,String> result=new HashMap<>(cards.get(0));result.putAll(beans.get(0));return Map.copyOf(result);
    }
    private static String name(String type){return type.substring(1,type.length()-1).replace('/','.');}
}
