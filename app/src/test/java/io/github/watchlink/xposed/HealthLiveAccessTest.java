package io.github.watchlink.xposed;

import io.github.watchlink.live.LiveWindowPayload;
import org.junit.Test;
import static org.junit.Assert.*;

public class HealthLiveAccessTest {
    public static boolean enabled() { return true; }
    public static boolean disabled() { return false; }
    public static boolean allowed(String pkg) { return "demo.shop".equals(pkg); }
    public static boolean failure(String pkg) { throw new IllegalStateException(); }

    private HealthLiveAccess policy(String master, String app) throws Exception {
        return new HealthLiveAccess(getClass().getMethod(master),getClass().getMethod(app,String.class));
    }

    @Test public void honorsBothSwitchesAndActualBusinessPackageBehindSystemProxy() throws Exception {
        var card = new LiveWindowPayload("UMS","ums:1","demo.shop","取餐","取餐码1234","店铺",
                "1234","PICK_UP",-1,0).withDeliveryIdentity("","com.oplus.exsystemservice");
        assertTrue(policy("enabled","allowed").allows(card));
        assertFalse(policy("disabled","allowed").allows(card));
        assertFalse(policy("enabled","failure").allows(card));
        assertFalse(policy("enabled","allowed").allows(card.withPackageName("demo.disabled")));
        assertFalse(policy("enabled","allowed").allows(card.withDeliveryIdentity("","demo.disabled")));
    }
}
