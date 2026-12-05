package io.github.watchlink.healthsync;

import java.time.*;
import java.util.*;

/** Natural-day display aggregation, using centi-degrees; no synthetic measurements. */
public final class TemperatureSeries {
    public record Sample(long time,int value){}
    public record Stats(int count,int min,int max,double mean,Sample latest){}
    public record Day(LocalDate date,long time,Stats stats){}
    public static List<Sample> between(Collection<Sample> values,long from,long until){
        if(until<from)return List.of();
        return values.stream().filter(p->p.time()>=from&&p.time()<=until).sorted(Comparator.comparingLong(Sample::time)).collect(java.util.stream.Collectors.toList());
    }
    public static Stats stats(Collection<Sample> values){
        if(values.isEmpty())return new Stats(0,0,0,Double.NaN,null);
        long sum=0;int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;Sample latest=null;
        for(var p:values){sum+=p.value();min=Math.min(min,p.value());max=Math.max(max,p.value());if(latest==null||p.time()>latest.time())latest=p;}
        return new Stats(values.size(),min,max,sum/(double)values.size(),latest);
    }
    public static List<Day> days(Collection<Sample> values,ZoneId zone){
        Map<LocalDate,List<Sample>> days=new TreeMap<>();for(var p:values)days.computeIfAbsent(Instant.ofEpochMilli(p.time()).atZone(zone).toLocalDate(),k->new ArrayList<>()).add(p);
        return days.entrySet().stream().map(e->{long start=e.getKey().atStartOfDay(zone).toInstant().toEpochMilli(),end=e.getKey().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();return new Day(e.getKey(),start+(end-start)/2,stats(e.getValue()));}).collect(java.util.stream.Collectors.toList());
    }
    private TemperatureSeries(){}
}
