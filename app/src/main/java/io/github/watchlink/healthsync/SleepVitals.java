package io.github.watchlink.healthsync;

import java.util.*;

/** Sleep-report averages and observed ranges. Awake intervals and gaps never contribute. */
public final class SleepVitals {
    public static List<SyncRecord> summarize(List<SyncRecord> timeline,List<SyncRecord> points,List<SyncRecord> reports) {
        List<SyncRecord> result=new ArrayList<>();
        for(var night:SleepTimeline.normalize(timeline))for(int kind:new int[]{SyncRecord.SLEEP_HEART,SyncRecord.SLEEP_OXYGEN,SyncRecord.SLEEP_HRV}) {
            int pointKind=switch(kind){case SyncRecord.SLEEP_HEART->SyncRecord.HEART;case SyncRecord.SLEEP_OXYGEN->SyncRecord.OXYGEN;default->SyncRecord.HRV;};
            Map<Long,Long> values=new TreeMap<>();
            for(var p:points)if(p.kind()==pointKind&&(pointKind!=SyncRecord.HEART||p.mode()==0)
                    &&night.stages().stream().anyMatch(stage->stage.value()!=2&&p.start()>=stage.start()&&p.start()<stage.end()))values.put(p.start(),p.value());
            long avg=0,min=0,max=0;int mode=1;
            if(!values.isEmpty()){avg=Math.round(values.values().stream().mapToLong(Long::longValue).average().orElseThrow());min=Collections.min(values.values());max=Collections.max(values.values());}
            for(var report:reports)if(report.kind()==kind&&report.start()==night.start()&&report.end()==night.end()){avg=report.value();mode=0;}
            if(avg<=0)continue;
            // A sparse observed range need not contain a source algorithm's nightly average.
            if(min>avg||max<avg){min=0;max=0;}
            result.add(new SyncRecord(kind,night.start(),night.end(),avg,min,max,mode,night.zone()));
        }
        return List.copyOf(result);
    }
    private SleepVitals(){}
}
