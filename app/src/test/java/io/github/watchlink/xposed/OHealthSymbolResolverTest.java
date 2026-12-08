package io.github.watchlink.xposed;
import org.junit.Test;
import org.junit.Assume;
import static org.junit.Assert.*;
public class OHealthSymbolResolverTest {
    @Test public void optionalInstalledApkContractsResolveUniquely() throws Exception {
        String apk=System.getenv("WATCHLINK_OHEALTH_APK"); Assume.assumeTrue(apk!=null);
        var symbols=OHealthSymbolResolver.resolve(null,apk);
        assertTrue("Missing anchors: "+symbols.keySet(),symbols.keySet().containsAll(OHealthSymbolResolver.REQUIRED));
        for(String tag:OHealthSymbolResolver.DEVICE_TAGS){assertNotNull(tag,symbols.get("DeviceMenu:"+tag));System.out.println(tag+"="+symbols.get("DeviceMenu:"+tag));}
        for(String key:new java.util.TreeSet<>(OHealthPanelSymbols.KEYS)){assertNotNull(key,symbols.get(key));System.out.println(key+"="+symbols.get(key));}
        for(String key:new java.util.TreeSet<>(OHealthEcgSymbols.KEYS)){assertNotNull(key,symbols.get(key));System.out.println(key+"="+symbols.get(key));}
        for(String key:new java.util.TreeSet<>(OHealthPhoneSymbols.KEYS)){assertNotNull(key,symbols.get(key));System.out.println(key+"="+symbols.get(key));}
        assertEquals("j60.h0#k",symbols.get("PhoneSleepCardBind"));
        assertEquals("bq.r#i",symbols.get("PhoneDailyPermissionBind"));
        assertEquals("com.heytap.sports.record.details.cards.m4#i",symbols.get("PhoneSportPermissionBind"));
        assertEquals("com.heytap.sports.record.details.cards.m4#t",symbols.get("PhoneSportPermissionRender"));
        assertTrue(symbols.containsKey("WristTemperatureCard"));
        assertTrue(symbols.containsKey("HrvRepository"));
        for(String key:java.util.List.of("SleepScoreAlgorithm","HrvPreviewMode","HrvPreviewData","HomePullRefresh","HomeBaseCard","HomeBaseCardBind","HomeBaseCardRefresh","HomeCardClasses"))assertNotNull(key,symbols.get(key));
        assertTrue(symbols.get("HomeCardClasses").split(";").length>=10);
    }
}
