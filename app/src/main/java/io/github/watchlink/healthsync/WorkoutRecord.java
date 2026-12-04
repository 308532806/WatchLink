package io.github.watchlink.healthsync;

import java.time.ZoneId;

/** Verified HiTrackMetaData summary. No generated GPS, lap or heart-rate samples. */
public record WorkoutRecord(long start, long end, int sourceType, long duration,
        long distance, long calories, int steps, int averageHeart, int averagePace,
        int bestPace, String zone) {
    public WorkoutRecord {
        if(start<=0 || end<=start || end-start>2L*86400000 || duration<=0 || duration>end-start+1000
                || distance<0 || distance>1000000 || calories<0 || calories>100000000
                || steps<0 || steps>200000 || averageHeart<0 || averageHeart>250
                || averagePace<0 || averagePace>7200 || bestPace<0 || bestPace>7200
                || zone==null || zone.length()>80) throw new IllegalArgumentException("INVALID_WORKOUT");
        mode(sourceType); ZoneId.of(zone);
    }
    // Huawei assets/SportTypeConfig.json; OPPO classes13 fb.f. Enable only sampled types.
    public static int mode(int sourceType) {
        return switch(sourceType) { case 257 -> 1; case 140 -> 211;
            default -> throw new IllegalArgumentException("WORKOUT_TYPE_UNVERIFIED"); };
    }
    @Override public String toString() { return "WorkoutRecord(type="+sourceType+")"; }
}
