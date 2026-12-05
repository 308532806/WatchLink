package io.github.watchlink.healthsync;

import java.lang.reflect.Method;
import java.util.*;
import org.json.JSONObject;

/** Native protobuf/encrypted-file adapter, resolved by format/error anchors rather than short symbols. */
public final class OHealthWorkoutFiles {
    private static final String PROTO="com.heytap.health.protocol.fitness.FitnessProtoV2$";
    private final ClassLoader loader;private final Method write,read;
    public OHealthWorkoutFiles(ClassLoader loader,Map<String,String> symbols)throws Exception {
        this.loader=loader;write=method(symbols.get("SportFileWrite"),String.class,byte[].class);read=method(symbols.get("SportFileRead"),String.class);
    }
    private Method method(String ref,Class<?>...args)throws Exception {
        if(ref==null)throw new IllegalStateException("WORKOUT_FILE_CONTRACT_UNAVAILABLE");String[] p=ref.split("#");Method m=Class.forName(p[0],false,loader).getDeclaredMethod(p[1],args);m.setAccessible(true);return m;
    }
    private Object builder(String name)throws Exception{return Class.forName(PROTO+name,false,loader).getMethod("newBuilder").invoke(null);}
    public String write(WorkoutRecord r,String id)throws Exception {
        Object gps=builder("SportRecordGpsData"),file=builder("SportRecordFilePB");
        List<Long> time=new ArrayList<>();List<Integer> lat=new ArrayList<>(),lon=new ArrayList<>(),state=new ArrayList<>();List<Float> speed=new ArrayList<>();
        for(var p:r.track().points()){time.add(p.time()/1000);lat.add((int)Math.round(p.latitude()*1e6));lon.add((int)Math.round(p.longitude()*1e6));state.add(1);speed.add(0f);}
        // No measured speed is supplied by the Huawei lbs stream. Keep the native missing value 0.
        for(var e:Map.of("Timestamp",time,"Latitude",lat,"Longitude",lon,"State",state,"Speed",speed).entrySet())HostDatabase.call(gps,"addAll"+e.getKey(),new Class<?>[]{Iterable.class},e.getValue());
        HostDatabase.call(file,"setSportId",new Class<?>[]{String.class},id);HostDatabase.call(file,"setOsType",new Class<?>[]{int.class},1);HostDatabase.call(file,"setDetailEncodingVersion",new Class<?>[]{int.class},1);
        Object points=HostDatabase.call(gps,"build");HostDatabase.call(file,"setGpsData",new Class<?>[]{points.getClass()},points);
        byte[] bytes=(byte[])HostDatabase.call(HostDatabase.call(file,"build"),"toByteArray");
        String path=(String)write.invoke(null,WorkoutRecord.mode(r.sourceType())+"_"+Long.toHexString(r.start()/1000)+"_"+Long.toHexString(r.end()/1000),bytes);
        if(path==null||!path.endsWith(".pbce")||!matches(path,r))throw new IllegalStateException("WORKOUT_TRACK_READBACK_MISMATCH");return path;
    }
    public boolean matches(String path,WorkoutRecord r)throws Exception {
        if(path==null||!path.endsWith(".pbce"))return false;
        Object row=read.invoke(null,path);if(row==null)return false;
        String data=(String)HostDatabase.call(row,"getData");String raw=new JSONObject(data).optString("gps","");String[] fields=raw.split(",");
        if(fields.length!=6+r.track().points().size()*5||!raw.startsWith("5,time,Lat,Long,state,speed,"))return false;
        for(int i=0;i<r.track().points().size();i++){var p=r.track().points().get(i);int k=6+i*5;if(Long.parseLong(fields[k])!=p.time()/1000||Math.abs(Double.parseDouble(fields[k+1])-p.latitude())>0.000002||Math.abs(Double.parseDouble(fields[k+2])-p.longitude())>0.000002)return false;}return true;
    }
}
