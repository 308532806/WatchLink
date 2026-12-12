package io.github.watchlink.xposed;

import java.io.File;
import org.junit.Assume;
import static org.junit.Assert.assertTrue;

/** Optional local APKs. An explicitly requested fixture must exist. */
final class HealthApkFixtures {
    static File health17010330() {
        return fixture("WATCHLINK_HUAWEI_17010330_APK", "/tmp/watchlink-apks/health.apk", "/tmp/watchlink-health.apk");
    }

    static File health17011300() {
        return fixture("WATCHLINK_HUAWEI_17011300_APK", "../Health.apk", "Health.apk");
    }

    private static File fixture(String variable, String... defaults) {
        String path = System.getenv(variable);
        if (path != null) {
            File apk = new File(path);
            assertTrue(variable + " must point to an APK", apk.isFile());
            return apk;
        }
        for (String name : defaults) {
            File apk = new File(name);
            if (apk.isFile()) return apk;
        }
        Assume.assumeTrue("Provide " + variable, false);
        throw new AssertionError();
    }

    private HealthApkFixtures() {}
}
