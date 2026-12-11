package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import java.io.BufferedInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ClockForwardCompatibilityTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void optionalActionsDoNotBlockForwardingAcrossSplitsOrCacheReload() throws Exception {
        String manager = "Lcom/oplus/alarmclock/alarmclock/AlarmStateManager;";
        Set<String> anchors = Set.of("Lcom/oplus/alarmclock/alert/AlarmKlaxon;",
                "Lcom/oplus/alarmclock/alert/AlarmService;", "Lcom/oplus/alarmclock/provider/ClockProvider;",
                "Lcom/oplus/alarmclock/AlarmClockApplication;", "Li3;");
        try (ZipFile apk = new ZipFile(Clock178RingPathTest.clock179Apk());
             var in = new BufferedInputStream(apk.getInputStream(apk.getEntry("classes2.dex")))) {
            var dex = DexBackedDexFile.fromInputStream(null, in);
            var core = new DexPool(dex.getOpcodes());
            var actions = new DexPool(dex.getOpcodes());
            var occurrence = new DexPool(dex.getOpcodes());
            var withoutPredicate = new DexPool(dex.getOpcodes());
            for (ClassDef type : dex.getClasses()) {
                if (anchors.contains(type.getType())) core.internClass(type);
                if (manager.equals(type.getType())) actions.internClass(type);
                if ("Lt7;".equals(type.getType())) {
                    occurrence.internClass(type);
                    List<Method> methods = new ArrayList<>();
                    for (Method m : type.getMethods()) {
                        if (!m.getName().equals("f") || !m.getParameterTypes().equals(List.of("Li3;"))) methods.add(m);
                    }
                    withoutPredicate.internClass(new ImmutableClassDef(type.getType(), type.getAccessFlags(),
                            type.getSuperclass(), type.getInterfaces(), type.getSourceFile(), type.getAnnotations(),
                            type.getFields(), methods));
                }
            }
            String base = split(core), nativeActions = split(actions), ring = split(occurrence);
            assertForwardOnly(base, ring);
            assertForwardOnly(base, split(withoutPredicate), nativeActions);
            assertTrue(ClockSymbolResolver.scanApk(base, ring, nativeActions).actionContractVerified());
            assertForwardOnly(base, ring, nativeActions, copySplit(nativeActions));
            assertNull(ClockSymbolResolver.scanApk(base, ring, copySplit(ring), nativeActions));
        }
    }

    private void assertForwardOnly(String... splits) {
        var cache = new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());
        for (String source : List.of("DEX_SCAN", "CACHE")) {
            var result = ClockSymbolResolver.resolve(cache, splits);
            assertNotNull(result);
            assertEquals(source, result.source());
            assertEquals("t7", result.occurrenceClass());
            assertEquals("field:c", result.scheduleGetter());
            assertFalse(result.actionContractVerified());
            assertTrue(result.dismissMethod().isEmpty());
            assertTrue(result.snoozeMethod().isEmpty());
        }
    }

    private String split(DexPool pool) throws Exception {
        File file = temp.newFile();
        var data = new MemoryDataStore();
        pool.writeTo(data);
        try (var out = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            out.putNextEntry(new ZipEntry("classes.dex"));
            out.write(data.getBuffer(), 0, data.getSize());
        }
        return file.getAbsolutePath();
    }

    private String copySplit(String source) throws Exception {
        File file = temp.newFile();
        Files.copy(new File(source).toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return file.getAbsolutePath();
    }
}
