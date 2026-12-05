package io.github.watchlink.healthsync;

/** Process-local readiness; local-only writes fail closed if the native upload gate is unavailable. */
public final class CloudPolicyRuntime {
    private static volatile boolean installed;
    public static void installed(){installed=true;}
    public static boolean ready(){return installed;}
    public static void removed(){installed=false;}
    private CloudPolicyRuntime(){}
}
