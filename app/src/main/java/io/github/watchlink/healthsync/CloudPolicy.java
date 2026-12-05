package io.github.watchlink.healthsync;

import android.database.Cursor;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Host-local upload exclusion ledger. Shared SQLite state protects every host process and retries. */
public final class CloudPolicy {
    public static final String LEDGER="WatchLinkLocalOnlyV1";
    public record Table(String name,String time,String source,boolean daily,boolean updated) {}
    public static final List<Table> TABLES=List.of(
        new Table("DBSportDataDetail","start_time","device_unique_id",false,true),new Table("DBSportDataStat","date","",true,true),
        new Table("DBOneTimeSport","start_time","device_unique_id",false,true),new Table("DBOneTimeSportStat","date","",true,true),
        new Table("DBHeartRate","data_created_timestamp","device_unique_id",false,true),new Table("DBHeartRateDataStatTable","date","",true,true),
        new Table("DBBloodOxygenSaturation","data_created_timestamp","device_unique_id",false,true),new Table("DBBloodOxygenSaturationDataStat","date","",true,true),
        new Table("DBStressTable","data_created_timestamp","device_unique_id",false,true),new Table("DBStressDataStatTable","date","",true,true),
        new Table("DBSleepTable","start_time","device_unique_id",false,true),new Table("DBSleepDataStatTable","date","",true,true),new Table("DBSleepDayStat","date","",true,true),
        new Table("DBSleepIndex","data_created_timestamp","device_unique_id",false,true),new Table("DBSleepHeartRateStat","date","",true,false),
        new Table("DBPhysicalMentalStatus","start_timestamp","data_client",false,false),new Table("DBPhysicalMentalStat","date","",true,false),
        new Table("DBWristTemperature","start_timestamp","data_client",false,false),new Table("DBWristTemperatureStat","date","",true,false),
        new Table("DBWeightBodyFatTable","measurement_timestamp","device_unique_id",false,false),new Table("DBECGRecord","start_time_stamp","device_unique_id",false,false));
    public record Range(String account,String table,long from,long until,int first,int last) {
        public Range {if(account==null||account.isBlank()||account.length()>256||TABLES.stream().noneMatch(t->t.name().equals(table))||from<0||until<from||first<19700101||last<first)throw new IllegalArgumentException("CLOUD_RANGE_INVALID");}
    }
    private static volatile List<Range> ranges=List.of();
    private static volatile boolean loaded;
    public static synchronized void replace(Collection<Range> values){ranges=List.copyOf(values);loaded=true;}
    public static synchronized void merge(Collection<Range> values){Set<Range> all=new LinkedHashSet<>(ranges);all.addAll(values);ranges=List.copyOf(all);}
    public static void reset(){loaded=false;ranges=List.of();}
    public static boolean loaded(){return loaded;}
    public static List<Range> snapshot(){return ranges;}
    public static List<Range> imported(String account,SyncBatch batch){
        Map<String,Map<Integer,long[]>> affected=new HashMap<>();
        for(var r:batch.records()){
            String[] tables=switch(r.kind()){
                case SyncRecord.ACTIVITY,SyncRecord.ACTIVITY_MINUTE -> new String[]{"DBSportDataDetail","DBSportDataStat"};
                case SyncRecord.HEART -> new String[]{"DBHeartRate","DBHeartRateDataStatTable"};
                case SyncRecord.OXYGEN -> new String[]{"DBBloodOxygenSaturation","DBBloodOxygenSaturationDataStat"};
                case SyncRecord.STRESS -> new String[]{"DBStressTable","DBStressDataStatTable"};
                case SyncRecord.SLEEP,SyncRecord.SLEEP_WINDOW,SyncRecord.BREATH,SyncRecord.SLEEP_HEART,SyncRecord.SLEEP_OXYGEN,SyncRecord.SLEEP_HRV -> new String[]{"DBSleepTable","DBSleepDataStatTable","DBSleepDayStat","DBSleepIndex","DBSleepHeartRateStat","DBPhysicalMentalStat"};
                case SyncRecord.HRV -> new String[]{"DBPhysicalMentalStatus","DBPhysicalMentalStat"};
                case SyncRecord.WRIST,SyncRecord.WRIST_NIGHT -> new String[]{"DBWristTemperature","DBWristTemperatureStat"};
                default -> new String[0];};
            // Sleep daily aggregates belong to the waking date; activity and other points to start.
            boolean sleep=r.kind()==SyncRecord.SLEEP||r.kind()==SyncRecord.SLEEP_WINDOW||r.kind()==SyncRecord.BREATH||r.kind()>=SyncRecord.SLEEP_HEART&&r.kind()<=SyncRecord.SLEEP_HRV;
            add(affected,tables,r.start(),r.end(),sleep?r.end():r.start(),ZoneId.of(r.zone()));
        }
        for(var r:batch.workouts())add(affected,new String[]{"DBOneTimeSport","DBOneTimeSportStat"},r.start(),r.end(),r.start(),ZoneId.of(r.zone()));
        for(var r:batch.scales())add(affected,new String[]{"DBWeightBodyFatTable"},r.time(),r.time(),r.time(),ZoneId.systemDefault());
        for(var r:batch.ecgs())add(affected,new String[]{"DBECGRecord"},r.start(),r.end(),r.start(),ZoneId.systemDefault());
        List<Range> result=new ArrayList<>();affected.forEach((table,days)->days.forEach((date,span)->result.add(new Range(account,table,span[0],span[1],date,date))));return result;
    }
    private static void add(Map<String,Map<Integer,long[]>> affected,String[] tables,long from,long until,long stamp,ZoneId zone){
        LocalDate d=Instant.ofEpochMilli(stamp).atZone(zone).toLocalDate();int date=d.getYear()*10000+d.getMonthValue()*100+d.getDayOfMonth();
        for(String table:tables){long[] span=affected.computeIfAbsent(table,k->new HashMap<>()).computeIfAbsent(date,k->new long[]{from,until});span[0]=Math.min(span[0],from);span[1]=Math.max(span[1],until);}
    }
    private static final Pattern PENDING=Pattern.compile("(?i)\\b(?:sync_status\\s*=\\s*(?:0|\\?)|updated\\s*=\\s*1)(?=\\s|[);]|$)");
    private static final Pattern TAIL=Pattern.compile("(?i)\\s+(?:order\\s+by|group\\s+by|limit|having)\\b");
    private static final Map<String,Pattern> FROM;
    static {Map<String,Pattern> patterns=new HashMap<>();for(Table t:TABLES)patterns.put(t.name(),Pattern.compile("(?i)\\bfrom\\s+`?"+t.name()+"`?(?:\\s+(?:AS\\s+)?([A-Za-z_][A-Za-z0-9_]*))?\\s+where\\s+"));FROM=Map.copyOf(patterns);}
    public static boolean isUpload(String sql){return sql!=null&&PENDING.matcher(sql).find();}
    public static String adaptSql(String sql){
        if(sql==null||sql.contains("/*WatchLinkLocalOnly*/")||!sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("select ")||!isUpload(sql))return sql;
        String lower=sql.toLowerCase(Locale.ROOT);
        for(Table t:TABLES){if(!lower.contains(t.name().toLowerCase(Locale.ROOT)))continue;Matcher from=FROM.get(t.name()).matcher(sql);if(!from.find())continue;
            String guard=loaded?protectedRow(t,from.group(1)==null?t.name():from.group(1)):"1";
            if(guard.equals("0"))return sql;int tail=tail(sql,from.end());return sql.substring(0,from.end())+"/*WatchLinkLocalOnly*/ NOT ("+guard+") AND ("+sql.substring(from.end(),tail)+")"+sql.substring(tail);
        }return sql;
    }
    private static int tail(String sql,int from){Matcher m=TAIL.matcher(sql);return m.find(from)?m.start():sql.length();}
    private static String quoted(String value){return "'"+value.replace("'","''")+"'";}
    private static String protectedRow(Table t,String alias){
        Map<String,List<String>> byAccount=new TreeMap<>();String column=alias+"."+t.time();
        for(Range r:ranges)if(r.table().equals(t.name()))byAccount.computeIfAbsent(r.account(),k->new ArrayList<>()).add(column+" BETWEEN "+(t.daily()?r.first():r.from())+" AND "+(t.daily()?r.last():r.until()));
        if(byAccount.isEmpty())return "0";List<String> clauses=new ArrayList<>();byAccount.forEach((account,spans)->clauses.add("("+alias+".ssoid="+quoted(account)+" AND ("+String.join(" OR ",new LinkedHashSet<>(spans))+"))"));
        String source=t.source().isEmpty()?"":" AND "+alias+"."+t.source()+" GLOB 'WatchLink:*' AND length("+alias+"."+t.source()+")=74";
        return "("+String.join(" OR ",clauses)+")"+source;
    }
    public static void settle(HostDatabase db,String account)throws Exception {
        Set<String> affected=new HashSet<>();for(Range r:ranges)if(r.account().equals(account))affected.add(r.table());
        for(Table t:TABLES)if(affected.contains(t.name()))db.execute("UPDATE "+t.name()+" SET sync_status=1"+(t.updated()?",updated=0":"")+" WHERE ssoid=? AND sync_status!=2 AND "+protectedRow(t,t.name()),account);
    }
    private CloudPolicy(){}
}
