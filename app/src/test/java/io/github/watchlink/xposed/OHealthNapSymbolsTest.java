package io.github.watchlink.xposed;
import org.junit.Test;
import org.junit.Assume;
import static org.junit.Assert.*;
public class OHealthNapSymbolsTest {
    @Test public void verifiesObfuscatedNativeContractFromRealApk() {
        String apk=System.getenv("WATCHLINK_OHEALTH_APK");Assume.assumeNotNull(apk);
        var found=OHealthNapSymbols.resolve(new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs()),new String[]{apk});
        assertEquals(7,found.size());assertEquals("j60.k0#m",found.get("callback"));
        assertEquals("f60.n#c",found.get("total"));assertEquals("f60.n#b",found.get("start"));
        assertEquals("f60.n#a",found.get("end"));assertEquals("j60.t0#y",found.get("visible"));assertEquals("j60.t0#n",found.get("style"));
    }
    @Test public void missingHostFailsClosed(){assertTrue(OHealthNapSymbols.scan("/missing.apk").isEmpty());}
}
