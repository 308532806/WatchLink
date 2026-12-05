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
    public static void initialize(HostDatabase db)throws Exception {
        db.execute("CREATE TABLE IF NOT EXISTS "+LEDGER+" (ssoid TEXT NOT NULL,data_table TEXT NOT NULL,from_time INTEGER NOT NULL,until_time INTEGER NOT NULL,from_date INTEGER NOT NULL,until_date INTEGER NOT NULL,PRIMARY KEY(ssoid,data_table,from_time,until_time))");
    }
    /** Must commit before any native insert: upload workers cannot observe an unprotected import. */
    public static void mark(HostDatabase db,String account,SyncBatch batch)throws Exception {
        Set<String> names=new HashSet<>();
        for(var r:batch.records())switch(r.kind()) {
            case SyncRecord.ACTIVITY,SyncRecord.ACTIVITY_MINUTE -> add(names,"DBSportDataDetail","DBSportDataStat");
            case SyncRecord.HEART -> add(names,"DBHeartRate","DBHeartRateDataStatTable");
            case SyncRecord.OXYGEN -> add(names,"DBBloodOxygenSaturation","DBBloodOxygenSaturationDataStat");
            case SyncRecord.STRESS -> add(names,"DBStressTable","DBStressDataStatTable");
            case SyncRecord.SLEEP,SyncRecord.SLEEP_WINDOW,SyncRecord.BREATH,SyncRecord.SLEEP_HEART,SyncRecord.SLEEP_OXYGEN,SyncRecord.SLEEP_HRV -> add(names,"DBSleepTable","DBSleepDataStatTable","DBSleepDayStat","DBSleepIndex","DBSleepHeartRateStat","DBPhysicalMentalStat");
            case SyncRecord.HRV -> add(names,"DBPhysicalMentalStatus","DBPhysicalMentalStat");
            case SyncRecord.WRIST,SyncRecord.WRIST_NIGHT -> add(names,"DBWristTemperature","DBWristTemperatureStat");
        }
        if(!batch.workouts().isEmpty())add(names,"DBOneTimeSport","DBOneTimeSportStat");
        if(!batch.scales().isEmpty())names.add("DBWeightBodyFatTable");if(!batch.ecgs().isEmpty())names.add("DBECGRecord");
        ZoneId zone=ZoneId.systemDefault();int first=date(Instant.ofEpochMilli(batch.from()).atZone(zone).toLocalDate().minusDays(1)),last=date(Instant.ofEpochMilli(batch.until()).atZone(zone).toLocalDate().plusDays(1));
        for(String table:names){
            long from=batch.from(),until=batch.until();int fromDate=first,untilDate=last;
            // The writer holds the Room transaction. Merge overlapping windows so today's
            // moving endpoint cannot grow the privacy ledger on every foreground refresh.
            for(;;){long previousFrom=from,previousUntil=until;
                try(Cursor c=db.query("SELECT MIN(from_time),MAX(until_time),MIN(from_date),MAX(until_date) FROM "+LEDGER+" WHERE ssoid=? AND data_table=? AND from_time<=? AND until_time>=?",account,table,Long.toString(until),Long.toString(from))){
                    if(c.moveToFirst()&&!c.isNull(0)){from=Math.min(from,c.getLong(0));until=Math.max(until,c.getLong(1));fromDate=Math.min(fromDate,c.getInt(2));untilDate=Math.max(untilDate,c.getInt(3));}
                }
                if(from==previousFrom&&until==previousUntil)break;
            }
            db.execute("DELETE FROM "+LEDGER+" WHERE ssoid=? AND data_table=? AND from_time<=? AND until_time>=?",account,table,until,from);
            db.execute("INSERT INTO "+LEDGER+" (ssoid,data_table,from_time,until_time,from_date,until_date) VALUES (?,?,?,?,?,?)",account,table,from,until,fromDate,untilDate);
        }
    }
    private static void add(Set<String> out,String...names){Collections.addAll(out,names);}
    private static int date(LocalDate d){return d.getYear()*10000+d.getMonthValue()*100+d.getDayOfMonth();}
    private static final Pattern PENDING=Pattern.compile("(?i)\\b(?:sync_status\\s*=\\s*(?:0|\\?)|updated\\s*=\\s*1)(?=\\s|[);]|$)");
    public static String adaptSql(String sql) {
        if(sql==null||sql.contains(LEDGER)||!sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("select ")||!PENDING.matcher(sql).find())return sql;
        for(Table t:TABLES) {
            Matcher from=Pattern.compile("(?i)\\bfrom\\s+`?"+t.name()+"`?(?:\\s+(?:AS\\s+)?([A-Za-z_][A-Za-z0-9_]*))?\\s+where\\s+").matcher(sql);
            if(!from.find())continue;
            String guard=protectedRow(t,from.group(1)==null?t.name():from.group(1));
            // Inject at WHERE so native placeholders, selected columns, ordering and limits are untouched.
            return sql.substring(0,from.end())+"NOT ("+guard+") AND ("+sql.substring(from.end(),tail(sql,from.end()))+")"+sql.substring(tail(sql,from.end()));
        }
        return sql;
    }
    private static int tail(String sql,int from){Matcher m=Pattern.compile("(?i)\\s+(?:order\\s+by|group\\s+by|limit|having)\\b").matcher(sql);return m.find(from)?m.start():sql.length();}
    private static String protectedRow(Table t,String alias) {
        String time=alias+"."+t.time(),range=t.daily()?time+" BETWEEN p.from_date AND p.until_date":time+">=p.from_time AND "+time+"<=p.until_time";
        String source=t.source().isEmpty()?"":" AND "+alias+"."+t.source()+" GLOB 'WatchLink:*' AND length("+alias+"."+t.source()+")=74";
        return "EXISTS (SELECT 1 FROM "+LEDGER+" p WHERE p.ssoid="+alias+".ssoid AND p.data_table='"+t.name()+"' AND "+range+source+")";
    }
    /** Native derived rows may reset pending status; the ledger continues excluding those retries. */
    public static void settle(HostDatabase db,String account)throws Exception {
        for(Table t:TABLES) {
            boolean affected;try(Cursor c=db.query("SELECT 1 FROM "+LEDGER+" WHERE ssoid=? AND data_table=? LIMIT 1",account,t.name())){affected=c.moveToFirst();}
            if(affected)db.execute("UPDATE "+t.name()+" SET sync_status=1"+(t.updated()?",updated=0":"")+" WHERE ssoid=? AND sync_status!=2 AND "+protectedRow(t,t.name()),account);
        }
    }
    private CloudPolicy(){}
}
