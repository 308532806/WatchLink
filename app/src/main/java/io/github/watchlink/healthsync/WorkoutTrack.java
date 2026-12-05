package io.github.watchlink.healthsync;

import java.util.*;

/** Actual Huawei MotionPath lbs samples. Coordinates remain in the declared source reference system. */
public record WorkoutTrack(String coordinate,List<Point> points) {
    public static final String GCJ_DEVICE="WatchLink:GCJ02";
    public String deviceType(){return coordinate.equals("GCJ02")?GCJ_DEVICE:"HuaweiWatch";}
    public static final int MAX_POINTS=120000;
    public record Point(long time,double latitude,double longitude) {
        public Point {if(time<=0||!Double.isFinite(latitude)||!Double.isFinite(longitude)||latitude<=-90||latitude>=90||longitude<=-180||longitude>=180||(latitude==0&&longitude==0))throw new IllegalArgumentException("INVALID_GPS_POINT");}
    }
    public WorkoutTrack {points=List.copyOf(points);if(points.size()>MAX_POINTS||!Set.of("","WGS84","GCJ02").contains(coordinate)||(!points.isEmpty()&&coordinate.isEmpty()))throw new IllegalArgumentException("GPS_CONTRACT");}
    public static WorkoutTrack empty(){return new WorkoutTrack("",List.of());}
    /** HiTrackMetaData -> MotionPathSimplify (Track_SportDataConvertUtil) legacy vendor rules. */
    public static String coordinate(String declared,String vendor,boolean modern){
        if(!modern){if("AMAP".equals(vendor))return "GCJ02";if("GOOGLE".equals(vendor))return "WGS84";}
        return Set.of("WGS84","GCJ02").contains(declared)?declared:"";
    }
    public static WorkoutTrack parse(String text,String coordinate,long start,long end) {
        if(!Set.of("WGS84","GCJ02").contains(coordinate)||text==null||text.isBlank())return empty();
        TreeMap<Long,Point> points=new TreeMap<>();
        for(String line:text.split("\\R")) {
            if(!line.startsWith("tp=lbs;"))continue;
            Map<String,String> fields=new HashMap<>();for(String part:line.split(";")){int eq=part.indexOf('=');if(eq>0)fields.put(part.substring(0,eq),part.substring(eq+1));}
            try {
                // MotionPathDataSwitch cloud import puts Location.timestamp in k and zero in t.
                // Other MotionPath exports use an index in k and epoch time in t. Accept only
                // an absolute timestamp within this session; never interpret an index as elapsed time.
                long time=epoch(fields.get("k"),start,end);
                if(time==0)time=epoch(fields.get("t"),start,end);
                if(time==0)continue;
                Point p=new Point(time,Double.parseDouble(fields.get("lat")),Double.parseDouble(fields.get("lon")));points.put(time,p);
            }catch(IllegalArgumentException|NullPointerException malformed){/* Preserve the workout summary if a coordinate is absent or invalid. */}
            if(points.size()>MAX_POINTS)throw new IllegalArgumentException("GPS_POINT_LIMIT");
        }
        return points.size()<2?empty():new WorkoutTrack(coordinate,new ArrayList<>(points.values()));
    }
    private static long epoch(String raw,long start,long end){
        if(raw==null)return 0;try{double value=Double.parseDouble(raw);if(!Double.isFinite(value))return 0;
            long millis=Math.round(value);if(millis>=start&&millis<=end)return millis;
            millis=Math.round(value*1000);return millis>=start&&millis<=end?millis:0;
        }catch(NumberFormatException invalid){return 0;}
    }
    public static String diagnostics(String text,String coordinate,long start,long end){
        int k=0,t=0,valid=0;Set<String> fields=new TreeSet<>();
        if(text!=null)for(String line:text.split("\\R"))if(line.startsWith("tp=lbs;")){
            Map<String,String> f=WorkoutDetail.fields(line);fields.addAll(f.keySet());
            if(epoch(f.get("k"),start,end)>0)k++;if(epoch(f.get("t"),start,end)>0)t++;
            try{new Point(start,Double.parseDouble(f.get("lat")),Double.parseDouble(f.get("lon")));valid++;}catch(RuntimeException ignored){}
        }
        return "coordinate="+(Set.of("WGS84","GCJ02").contains(coordinate)?coordinate:"unspecified")+" keyTimes="+k+" valueTimes="+t+" validCoordinates="+valid+" fields="+fields;
    }
    @Override public String toString(){return "WorkoutTrack(points="+points.size()+")";}
}
