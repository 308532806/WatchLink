package io.github.watchlink.healthsync;

/** Unknown legacy state remains closed, but never requires a permanently polling thread. */
public final class CloudPolicyStartup {
    public static boolean canLoad(boolean migrated,boolean legacyProvenAbsent){return migrated||legacyProvenAbsent;}
    public static long retryDelay(int failures,boolean enabled){
        if(failures>=(enabled?5:1))return -1;
        return 250L << failures;
    }
    private CloudPolicyStartup(){}
}
