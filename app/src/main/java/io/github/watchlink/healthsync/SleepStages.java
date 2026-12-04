package io.github.watchlink.healthsync;

/** Verified against Huawei HiCoreSleepStat and OHealth SleepStat, not reference-module constants. */
public final class SleepStages {
    public static int fromHuawei(int type) {
        return switch(type) { case 22101 -> 4; case 22102 -> 5; case 22103 -> 3; case 22104 -> 2; case 22105 -> 6;
            default -> throw new IllegalArgumentException("UNKNOWN_HUAWEI_SLEEP_STAGE"); };
    }
    public static int toOHealth(long stage) {
        return switch((int)stage) { case 2 -> 5; case 3 -> 2; case 4 -> 4; case 5 -> 3;
            default -> throw new IllegalArgumentException("NO_NATIVE_STAGED_EQUIVALENT"); };
    }
    /** SleepPiece uses awake=0; legacy Sleep rows use awake=5 (c60.i, classes15.dex). */
    public static int toPiece(long stage) { return stage==2 ? 0 : toOHealth(stage); }
    private SleepStages() {}
}
