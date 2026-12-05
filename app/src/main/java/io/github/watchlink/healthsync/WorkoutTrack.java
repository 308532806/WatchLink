package io.github.watchlink.healthsync;

import java.util.*;

/** Actual Huawei MotionPath lbs samples. Coordinates remain in the declared source reference system. */
public record WorkoutTrack(String coordinate,List<Point> points) {
    public static final int MAX_POINTS=120000;
    public record Point(long time,double latitude,double longitude) {
        public Point {if(time<=0||!Double.isFinite(latitude)||!Double.isFinite(longitude)||latitude<=-90||latitude>=90||longitude<=-180||longitude>=180||(latitude==0&&longitude==0))throw new IllegalArgumentException("INVALID_GPS_POINT");}
    }
    public WorkoutTrack {points=List.copyOf(points);if(points.size()>MAX_POINTS||!Set.of("","WGS84","GCJ02").contains(coordinate)||(!points.isEmpty()&&coordinate.isEmpty()))throw new IllegalArgumentException("GPS_CONTRACT");}
    public static WorkoutTrack empty(){return new WorkoutTrack("",List.of());}
    public static WorkoutTrack parse(String text,String coordinate,long start,long end) {
        if(!Set.of("WGS84","GCJ02").contains(coordinate)||text==null||text.isBlank())return empty();
        TreeMap<Long,Point> points=new TreeMap<>();
        for(String line:text.split("\\R")) {
            if(!line.startsWith("tp=lbs;"))continue;
            Map<String,String> fields=new HashMap<>();for(String part:line.split(";")){int eq=part.indexOf('=');if(eq>0)fields.put(part.substring(0,eq),part.substring(eq+1));}
            try {
                // MotionPath export uses t, not k (k is a sequence index). Watch time is in seconds;
                // phone recordings can use milliseconds. Require either to fall inside this session.
                double raw=Double.parseDouble(fields.getOrDefault("t","NaN"));if(!Double.isFinite(raw))continue;
                long time=Math.round(raw);if(time<start||time>end)time=Math.round(raw*1000);
                if(time<start||time>end)continue;
                Point p=new Point(time,Double.parseDouble(fields.get("lat")),Double.parseDouble(fields.get("lon")));points.put(time,p);
            }catch(IllegalArgumentException|NullPointerException malformed){/* Preserve the workout summary if a coordinate is absent or invalid. */}
            if(points.size()>MAX_POINTS)throw new IllegalArgumentException("GPS_POINT_LIMIT");
        }
        return points.size()<2?empty():new WorkoutTrack(coordinate,new ArrayList<>(points.values()));
    }
    @Override public String toString(){return "WorkoutTrack(points="+points.size()+")";}
}
