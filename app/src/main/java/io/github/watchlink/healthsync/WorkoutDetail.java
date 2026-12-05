package io.github.watchlink.healthsync;

import java.util.*;

/** Huawei MotionPath streams. Keep independent sample times: missing values are never
 * filled with zero, interpolated or aligned by list index. Values use native OPPO units. */
public record WorkoutDetail(Map<String,List<Sample>> series,List<Lap> laps) {
    public static final int MAX_POINTS=120000;
    public static final Set<String> KEYS=Set.of("heartRate","frequency","elevation","pace","recoveryHeartRate","speed");
    public record Sample(long time,double value){public Sample{if(time<=0||!Double.isFinite(value))throw new IllegalArgumentException("WORKOUT_SAMPLE_INVALID");}}
    public record Lap(int meters,int seconds,int pace){public Lap{if(meters<=0||meters>100000||seconds<=0||seconds>86400||pace<=0||pace>7200)throw new IllegalArgumentException("WORKOUT_LAP_INVALID");}}
    public WorkoutDetail {
        Map<String,List<Sample>> copy=new TreeMap<>();int count=0;
        for(var e:series.entrySet()){if(!KEYS.contains(e.getKey()))throw new IllegalArgumentException("WORKOUT_SERIES_INVALID");List<Sample> points=List.copyOf(e.getValue());count+=points.size();long previous=0;for(var p:points){if(p.time()<=previous)throw new IllegalArgumentException("WORKOUT_SAMPLE_ORDER");previous=p.time();}if(!points.isEmpty())copy.put(e.getKey(),points);}
        if(count>MAX_POINTS||laps.size()>1000)throw new IllegalArgumentException("WORKOUT_DETAIL_LIMIT");series=Collections.unmodifiableMap(copy);laps=List.copyOf(laps);
    }
    public static WorkoutDetail empty(){return new WorkoutDetail(Map.of(),List.of());}
    public boolean isEmpty(){return series.isEmpty()&&laps.isEmpty();}
    public static WorkoutDetail parse(String text,long start,long end){
        if(text==null||text.isBlank())return empty();Map<String,TreeMap<Long,Sample>> samples=new TreeMap<>();TreeMap<Integer,Double> splits=new TreeMap<>();int count=0;
        for(String line:text.split("\\R")){Map<String,String> f=fields(line);String tp=f.get("tp");if(tp==null)continue;
            try{
                double value=Double.parseDouble(f.getOrDefault("v","NaN"));if(!Double.isFinite(value))continue;
                if(tp.equals("p-m")){long key=Long.parseLong(f.get("k"));int meters=(int)(key/100000)*10;if(meters>0&&meters<=1000000&&value>0&&value<=86400)splits.put(meters,value);continue;}
                String key=switch(tp){case "h-r"->"heartRate";case "s-r","cad"->"frequency";case "alt"->"elevation";case "rs"->"speed";case "r-r-h"->"recoveryHeartRate";default->null;};if(key==null)continue;
                long time=time(f.get("k"),start,key.equals("recoveryHeartRate")?end+180000:end);if(time==0)continue;
                if(key.equals("heartRate")||key.equals("recoveryHeartRate")){if(value<1||value>250)continue;}
                if(key.equals("frequency")&&(value<0||value>400))continue;
                if(key.equals("elevation")){if(value< -1000||value>12000)continue;value=Math.round(value*10);}
                if(key.equals("speed")){if(value<=0||value>1000)continue;value/=10.0;}
                samples.computeIfAbsent(key,k->new TreeMap<>()).put(time,new Sample(time,value));if(++count>MAX_POINTS)throw new IllegalStateException("WORKOUT_DETAIL_LIMIT");
            }catch(IllegalArgumentException|NullPointerException malformed){/* Invalid source samples do not discard a valid workout. */}
        }
        if(samples.containsKey("speed")){var pace=new TreeMap<Long,Sample>();for(var p:samples.get("speed").values()){double value=1000/p.value();if(value>=30&&value<=7200)pace.put(p.time(),new Sample(p.time(),Math.round(value)));}samples.put("pace",pace);}
        List<Lap> laps=new ArrayList<>();int previous=0;for(var e:splits.entrySet()){
            int meters=e.getKey()-previous;if(meters>0&&meters<=1000){int seconds=(int)Math.round(e.getValue()),pace=(int)Math.round(e.getValue()*1000/meters);if(seconds>0&&pace<=7200)laps.add(new Lap(meters,seconds,pace));}previous=e.getKey();
        }
        Map<String,List<Sample>> result=new TreeMap<>();samples.forEach((key,value)->result.put(key,new ArrayList<>(value.values())));return new WorkoutDetail(result,laps);
    }
    static Map<String,String> fields(String line){Map<String,String> out=new HashMap<>();for(String part:line.split(";")){int eq=part.indexOf('=');if(eq>0)out.put(part.substring(0,eq),part.substring(eq+1));}return out;}
    static long time(String raw,long start,long end){try{long t=Math.round(Double.parseDouble(raw));if(t>=start&&t<=end)return t;if(t>=start/1000&&t<=end/1000)return t*1000;return 0;}catch(Exception e){return 0;}}
    public double speed(long time){List<Sample> values=series.getOrDefault("speed",List.of());int low=0,high=values.size()-1;while(low<=high){int mid=(low+high)>>>1;Sample p=values.get(mid);if(p.time()==time)return p.value();if(p.time()<time)low=mid+1;else high=mid-1;}return 0;}
    /** True only when protobuf's single shared timestamp vector loses no sparse samples. */
    public boolean aligned(){List<Long> times=null;for(var e:series.entrySet()){if(Set.of("speed","recoveryHeartRate").contains(e.getKey()))continue;List<Long> current=e.getValue().stream().map(Sample::time).collect(java.util.stream.Collectors.toList());if(times==null)times=current;else if(!times.equals(current))return false;}return true;}
    public Map<String,String> nativeColumns(){Map<String,String> out=new TreeMap<>();for(var e:series.entrySet()){if(e.getKey().equals("speed"))continue;StringBuilder csv=new StringBuilder("2,time,").append(e.getKey().equals("recoveryHeartRate")?"heartRate":e.getKey());for(var p:e.getValue())csv.append(',').append(p.time()).append(',').append(Math.round(p.value()));out.put(e.getKey(),csv.toString());}
        if(!laps.isEmpty()){StringBuilder csv=new StringBuilder("4,segType,duration,distance,pace");for(var lap:laps)csv.append(",11,").append(lap.seconds()).append(',').append(lap.meters()*10).append(',').append(lap.pace());out.put("seg",csv.toString());}return out;}
    @Override public String toString(){return "WorkoutDetail(series="+series.size()+",laps="+laps.size()+")";}
}
