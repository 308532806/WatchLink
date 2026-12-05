package io.github.watchlink.healthsync;

import java.time.*;
import java.util.*;

/** Bounded domains/days: a busy week is never a single Binder transaction or native write batch. */
public final class SyncWindowPlan {
    public record Window(int mask,long from,long until,String key) {
        public List<Window> split() {
            long minimum=(mask&((1<<SyncRecord.SLEEP)|(1<<SyncRecord.ACTIVITY)))!=0?86400000L:60000L;
            if(until-from<=minimum)return List.of();long middle=from+(until-from)/2;
            return List.of(new Window(mask,from,middle,key+":L"),new Window(mask,middle,until,key+":R"));
        }
    }
    public static List<Window> create(int mask,long now,ZoneId zone) {
        LocalDate today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();List<Window> result=new ArrayList<>();
        for(int kind:new int[]{SyncRecord.ACTIVITY,SyncRecord.HEART,SyncRecord.OXYGEN,SyncRecord.STRESS,SyncRecord.HRV})if((mask&(1<<kind))!=0)
            for(int ago=7;ago>=0;ago--)add(result,1<<kind,today.minusDays(ago),today.minusDays(ago).plusDays(1),now,zone);
        if((mask&(1<<SyncRecord.SLEEP))!=0)add(result,(1<<SyncRecord.SLEEP)|(1<<SyncRecord.BREATH),today.minusDays(7),today.plusDays(1),now,zone);
        if((mask&(1<<SyncRecord.WRIST))!=0)add(result,1<<SyncRecord.WRIST,today.minusDays(365),today.plusDays(1),now,zone);
        for(int bit:new int[]{HealthSyncConfig.WORKOUT_BIT,HealthSyncConfig.SCALE_BIT,HealthSyncConfig.ECG_BIT})if((mask&(1<<bit))!=0)
            for(int ago=90;ago>=0;ago-=7)add(result,1<<bit,today.minusDays(ago),today.minusDays(ago).plusDays(7),now,zone);
        return List.copyOf(result);
    }
    private static void add(List<Window> out,int mask,LocalDate start,LocalDate end,long now,ZoneId zone){long from=start.atStartOfDay(zone).toInstant().toEpochMilli(),until=Math.min(now,end.atStartOfDay(zone).toInstant().toEpochMilli());if(until>from)out.add(new Window(mask,from,until,mask+":"+start+":"+end));}
    private SyncWindowPlan(){}
}
