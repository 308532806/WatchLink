package io.github.watchlink.healthsync;

import java.util.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** One claimed scale measurement. Source dictionary units are kg, percent, kcal/day and years. */
public record ScaleRecord(String source,long time,Map<Integer,Double> values) {
    public static final Set<Integer> TYPES=Set.of(2004,2001,2022,2023,2024,2025,2026,2027,2028,2029,2030,2033,2051,2053);
    public ScaleRecord {
        if(source==null||!source.matches("[0-9a-f]{64}")||time<=0||values==null||!values.containsKey(2004))
            throw new IllegalArgumentException("SCALE_IDENTITY");
        values=Map.copyOf(values);
        for(var e:values.entrySet()) {
            int type=e.getKey(); double value=e.getValue();
            double max=switch(type) {case 2004,2025->500; case 2001,2028,2029,2033->100;case 2022->200;case 2023,2053->150;
                case 2024->10000;case 2026->59;case 2027->5;case 2030->99;case 2051->255;default->-1;};
            if(!TYPES.contains(type)||!Double.isFinite(value)||value<=0||value>max)throw new IllegalArgumentException("SCALE_VALUE");
        }
    }
    public String grams(){return BigDecimal.valueOf(values.get(2004)).multiply(BigDecimal.valueOf(1000)).setScale(0,RoundingMode.HALF_UP).toPlainString();}
    public static int metric(int type) { return switch(type) {
        case 2022->0;case 2001->1;case 2026->5;case 2023->7;case 2053->9;case 2033->11;case 2025->12;case 2028->13;
        case 2027->16;case 2030->17;case 2024->18;case 2029->19;default->-1;
    }; }
    public static String decimal(double value){return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();}
    @Override public String toString(){return "ScaleRecord(fields="+values.size()+")";}
}
