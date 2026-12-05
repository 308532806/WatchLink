package io.github.watchlink.healthsync;

import java.time.ZoneId;

/** Verified HiTrackMetaData summary. No generated GPS, lap or heart-rate samples. */
public record WorkoutRecord(long start, long end, int sourceType, long duration,
        long distance, long calories, int steps, int averageHeart, int averagePace,
        int bestPace, String zone,WorkoutTrack track,WorkoutDetail detail,int averageCadence,int bestCadence) {
    public WorkoutRecord(long start,long end,int sourceType,long duration,long distance,long calories,int steps,int averageHeart,int averagePace,int bestPace,String zone,WorkoutTrack track,WorkoutDetail detail){this(start,end,sourceType,duration,distance,calories,steps,averageHeart,averagePace,bestPace,zone,track,detail,0,0);}
    public WorkoutRecord(long start,long end,int sourceType,long duration,long distance,long calories,int steps,int averageHeart,int averagePace,int bestPace,String zone,WorkoutTrack track){this(start,end,sourceType,duration,distance,calories,steps,averageHeart,averagePace,bestPace,zone,track,WorkoutDetail.empty());}
    public WorkoutRecord(long start,long end,int sourceType,long duration,long distance,long calories,int steps,int averageHeart,int averagePace,int bestPace,String zone){this(start,end,sourceType,duration,distance,calories,steps,averageHeart,averagePace,bestPace,zone,WorkoutTrack.empty());}
    public WorkoutRecord {
        if(start<=0 || end<=start || end-start>2L*86400000 || duration<=0 || duration>end-start+1000
                || distance<0 || distance>1000000 || calories<0 || calories>100000000
                || steps<0 || steps>200000 || averageHeart<0 || averageHeart>250
                || averagePace<0 || averagePace>7200 || bestPace<0 || bestPace>7200
                || averageCadence<0 || averageCadence>400 || bestCadence<0 || bestCadence>400
                || zone==null || zone.length()>80) throw new IllegalArgumentException("INVALID_WORKOUT");
        mode(sourceType); ZoneId.of(zone);if(detail==null)throw new IllegalArgumentException("WORKOUT_DETAIL_INVALID");
        for(var e:detail.series().entrySet())for(var p:e.getValue())if(p.time()<start||p.time()>end+(e.getKey().equals("recoveryHeartRate")?180000:0))throw new IllegalArgumentException("WORKOUT_SAMPLE_OUTSIDE_SESSION");
        if(track==null)throw new IllegalArgumentException("GPS_CONTRACT");
        for(var p:track.points())if(p.time()<start||p.time()>end)throw new IllegalArgumentException("GPS_OUTSIDE_WORKOUT");
    }
    // Huawei assets/SportTypeConfig.json and OPPO native sport constants, verified in the APK contract test.
    public static int mode(int sourceType) {
        return switch(sourceType) { case 257 -> 1; case 258 -> 2; case 264 -> 10; case 281 -> 19;
            case 259 -> 3; case 265,141 -> 34; case 262 -> 7; case 266 -> 809;
            case 260 -> 36; case 282 -> 506; case 280 -> 37; case 279 -> 35; case 283 -> 908;
            case 129 -> 31; case 140 -> 211; case 274 -> 33; case 273 -> 32;
            case 271 -> 604; case 128 -> 608; case 130 -> 610; case 133 -> 607;
            case 137 -> 12; case 138 -> 311;
            default -> {if(sourceType<0||sourceType>100000)throw new IllegalArgumentException("WORKOUT_TYPE_UNVERIFIED");yield 35;} };
    }
    public static String label(int sourceType){return switch(sourceType){
        case 257->"户外步行";case 258->"户外跑步";case 264->"室内跑步";case 281->"室内步行";case 259->"户外骑行";case 265,141->"室内单车";
        case 262->"泳池游泳";case 266->"开放水域游泳";case 260->"登山";case 282->"徒步";case 280->"越野跑";case 279->"自由训练";case 283->"跳绳";
        case 129->"羽毛球";case 140->"力量训练";case 274->"划船机";case 273->"椭圆机";case 271->"篮球";case 128->"乒乓球";case 130->"网球";case 133->"排球";case 137->"瑜伽";case 138->"普拉提";
        default->"其他运动（华为类型 "+sourceType+"）";};}
    @Override public String toString() { return "WorkoutRecord(type="+sourceType+")"; }
}
