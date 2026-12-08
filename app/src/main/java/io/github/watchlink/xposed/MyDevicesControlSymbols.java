package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.BufferedInputStream;
import java.util.*;
import java.util.zip.ZipFile;

/** 17.25.15: concrete ISettingsRepository + Bundle pull carrying the native panel keys. */
final class MyDevicesControlSymbols {
    static final String SETTINGS = "com.oplus.mydevices.domain.ports.settings.ISettingsRepository";
    static final String CARDS = "com.oplus.mydevices.domain.ports.cards.ICardsProxyManager";
    static Map<String,String> resolve(ApkSymbolCache cache, String[] sources) {
        String fingerprint=ApkSymbolCache.fingerprint("control-v1",sources);
        Map<String,String> saved=cache.read(fingerprint);
        if(saved.keySet().containsAll(Set.of("settings","pull")))return saved;
        Map<String,String> found=scan(sources);
        if(!found.isEmpty())cache.write(fingerprint,found);
        return found;
    }
    static Map<String,String> scan(String... sources) {
        Set<String> settings=new HashSet<>(),pull=new HashSet<>();
        try {
            for(String source:sources)try(ZipFile zip=new ZipFile(source)) {
                var entries=zip.entries();
                while(entries.hasMoreElements()) {
                    var entry=entries.nextElement();if(!entry.getName().matches("classes[0-9]*\\.dex"))continue;
                    try(var in=new BufferedInputStream(zip.getInputStream(entry))) {
                        for(ClassDef cls:DexBackedDexFile.fromInputStream(null,in).getClasses()) {
                            if(AccessFlags.ABSTRACT.isSet(cls.getAccessFlags()))continue;
                            String name=cls.getType().substring(1,cls.getType().length()-1).replace('/','.');
                            for(Method method:cls.getMethods()) {
                                if(method.getImplementation()==null||AccessFlags.STATIC.isSet(method.getAccessFlags()))continue;
                                if(cls.getInterfaces().contains("L"+SETTINGS.replace('.','/')+";")
                                        &&method.getName().equals("getOrderList")&&method.getParameterTypes().isEmpty()
                                        &&method.getReturnType().equals("Ljava/util/List;"))settings.add(name);
                                if(method.getParameterTypes().equals(List.of("Landroid/os/Bundle;"))
                                        &&method.getReturnType().equals("Landroid/os/Bundle;")) {
                                    Set<String> strings=new HashSet<>();
                                    for(var instruction:method.getImplementation().getInstructions())if(instruction instanceof ReferenceInstruction ref
                                            &&ref.getReference() instanceof StringReference text)strings.add(text.getString());
                                    if(strings.containsAll(Set.of("plugin_version","panel_device_order")))pull.add(name+"#"+method.getName());
                                }
                            }
                        }
                    }
                }
            }
        }catch(Exception unavailable){return Map.of();}
        return settings.size()==1&&pull.size()==1?Map.of("settings",settings.iterator().next(),"pull",pull.iterator().next()):Map.of();
    }
}
