package io.github.watchlink.healthsync;

import java.time.*;
import java.util.*;

/** Huawei's actual minute intervals, never a distribution synthesized from a day total. */
public final class ActivityMinutes {
    public record Sample(long client,int type,long start,long end,long value,int unit,String zone) {}
    public static List<SyncRecord> normalize(List<Sample> input) {
        Map<String,Sample> latest=new LinkedHashMap<>();
        for(var s:input) {
            if((s.type()<2||s.type()>4)&&s.type()!=7||s.unit()!=0||s.start()<=0||s.start()%60000!=0||s.end()-s.start()!=60000||s.value()<0)
                throw new IllegalArgumentException("ACTIVITY_MINUTE_CONTRACT");
            if(s.type()==7&&!Set.of(0L,1L,2L,3L,6L,7L,8L).contains(s.value()))throw new IllegalArgumentException("ACTIVITY_INTENSITY_CONTRACT");
            ZoneId.of(s.zone());latest.put(s.client()+":"+s.type()+":"+s.start(),s);
        }
        Map<Long,long[]> values=new TreeMap<>();Map<Long,String> zones=new HashMap<>();
        for(var s:latest.values()) {
            if(zones.containsKey(s.start())&&!zones.get(s.start()).equals(s.zone()))throw new IllegalArgumentException("ACTIVITY_MINUTE_ZONE_CONFLICT");
            zones.put(s.start(),s.zone());long[] v=values.computeIfAbsent(s.start(),t->new long[4]);
            // Multiple client entries for the same physical watch do not add another copy of a minute.
            int index=s.type()==7?3:s.type()-2;long value=s.type()==7?(s.value()>0?1:0):s.value();v[index]=Math.max(v[index],value);
        }
        List<SyncRecord> result=new ArrayList<>();
        for(var e:values.entrySet()) {long[] v=e.getValue();
            result.add(new SyncRecord(SyncRecord.ACTIVITY_MINUTE,e.getKey(),e.getKey()+60000,v[0],v[1],v[2],(int)v[3],zones.get(e.getKey())));
        }
        return List.copyOf(result);
    }
    public static Map<LocalDate,long[]> totals(List<SyncRecord> records) {
        Map<LocalDate,long[]> result=new TreeMap<>();
        for(var r:records)if(r.kind()==SyncRecord.ACTIVITY_MINUTE){LocalDate day=Instant.ofEpochMilli(r.start()).atZone(ZoneId.of(r.zone())).toLocalDate();long[] v=result.computeIfAbsent(day,d->new long[3]);v[0]=Math.addExact(v[0],r.value());v[1]=Math.addExact(v[1],r.distance());v[2]=Math.addExact(v[2],r.calories());}
        return result;
    }
    private ActivityMinutes(){}
}
