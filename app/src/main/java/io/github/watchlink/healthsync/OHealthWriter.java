package io.github.watchlink.healthsync;

import androidx.annotation.RequiresApi;
import android.content.Context;
import android.database.Cursor;
import io.github.watchlink.alarm.probe.ProbeLog;
import java.lang.reflect.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** OHealth 6.11.11 native models/API. Native merge, statistics and cloud synchronization stay enabled. */
@RequiresApi(34)
public final class OHealthWriter {
    private static final String MODEL = "com.heytap.databaseengine.model.";
    private final ClassLoader loader;
    private final HostDatabase db;
    private final Object api;
    private final BooleanSupplier enabled;
    private final String account;
    private final android.content.SharedPreferences progress;
    private final long deadline=android.os.SystemClock.elapsedRealtime()+8*60000;
    private String device;
    private int inserted, unchanged;

    public OHealthWriter(Context app, ClassLoader loader, BooleanSupplier enabled) throws Exception {
        if(app.getPackageManager().getPackageInfo(HealthSyncConfig.OHEALTH,0).getLongVersionCode()!=6111100L)
            throw new IllegalStateException("OPPO_VERSION_UNVERIFIED");
        this.loader = loader; this.enabled = enabled;
        progress=app.getSharedPreferences("watchlink_health_sync_fingerprints_v1",Context.MODE_PRIVATE);
        db = HostDatabase.ohealth(loader, app);
        account = currentAccount();
        String oldest=LocalDate.now().minusDays(14).format(DateTimeFormatter.BASIC_ISO_DATE);
        var expiry=progress.edit(); boolean expired=false;
        for(String key:progress.getAll().keySet())if(key.matches("[0-9a-f]{64}:[0-9]{8}")&&key.substring(65).compareTo(oldest)<0) { expiry.remove(key); expired=true; }
        if(expired)expiry.apply();
        api = type("com.heytap.databaseengine.api.SportHealthDataAPI").getMethod("getInstance").invoke(null);
    }
    public String accountToken() throws Exception { return HuaweiHealthReader.hash(account); }
    private String currentAccount() throws Exception {
        Class<?> util = type("com.heytap.databaseengineservice.store.AccountUtil");
        String value = (String)HostDatabase.call(util.getField("INSTANCE").get(null), "getSsoid");
        if (value == null || value.isBlank() || value.equals("0") || value.startsWith("com."))
            throw new IllegalStateException("OPPO_LOGIN_REQUIRED");
        return value;
    }
    private void guard() throws Exception {
        if(android.os.SystemClock.elapsedRealtime()>deadline) throw new IllegalStateException("BATCH_DEADLINE");
        if (Thread.currentThread().isInterrupted() || !enabled.getAsBoolean()) throw new IllegalStateException("SYNC_DISABLED");
        if (!account.equals(currentAccount())) throw new IllegalStateException("OPPO_ACCOUNT_CHANGED");
    }
    public String write(SyncBatch batch, boolean singleHeart) throws Exception {
        guard(); device = "WatchLink:" + batch.source();
        List<SyncRecord> records = singleHeart ? batch.records().stream().filter(r -> r.kind() == SyncRecord.HEART)
                .sorted(Comparator.comparingLong(SyncRecord::start).reversed()).limit(1).toList() : batch.records();
        // Validate the complete sleep plan before the first native mutation.
        List<SleepTimeline.Night> nights = SleepTimeline.normalize(records);
        activityMinutes(records,batch.from(),batch.until());
        for (int kind : new int[]{SyncRecord.HEART, SyncRecord.OXYGEN, SyncRecord.STRESS, SyncRecord.ACTIVITY}) {
            ProbeLog.info("HEALTH_SYNC_IMPORT kind="+kind+" count="+records.stream().filter(r->r.kind()==kind).count());
            List<Object> pending = new ArrayList<>(); List<SyncRecord> expected = new ArrayList<>();
            for (SyncRecord r : records) if (r.kind() == kind) {
                guard();
                if (matches(r)) { unchanged++; continue; }
                pending.add(model(r)); expected.add(r);
                if (pending.size() == 256) { flush(table(kind), pending, expected); pending.clear(); expected.clear(); }
            }
            if (!pending.isEmpty()) flush(table(kind), pending, expected);
        }
        if (!nights.isEmpty()) sleep(nights,batch.from(),batch.until());
        hrv(records);
        sleepVitals(records,nights);
        for(var r:records)if(r.kind()==SyncRecord.WRIST)wrist(r);
        if(!singleHeart) for(WorkoutRecord r:batch.workouts())workout(r);
        if(!singleHeart)for(ScaleRecord r:batch.scales())scale(r);
        if(!singleHeart)for(var r:batch.ecgs())ecg(r);
        verifyActivity(records,batch.from(),batch.until());
        guard();
        ProbeLog.info("HEALTH_SYNC_WRITE_OK changed=" + inserted + " unchanged=" + unchanged + " sessions=" + nights.size());
        return "同步完成：更新 " + inserted + " 条，已一致 " + unchanged + " 条；睡眠 " + nights.size() + " 段；运动记录 "+(singleHeart?0:batch.workouts().size())+" 条；体重秤 "+(singleHeart?0:batch.scales().size())+" 次；ECG "+(singleHeart?0:batch.ecgs().size())+" 条";
    }
    private Map<Long,long[]> readActivityMinutes(long from,long until)throws Exception {
        Map<Long,long[]> result=new HashMap<>();
        try(Cursor c=db.query("SELECT start_time,end_time,steps,distance,calories,sport_mode,display,sync_status,workout FROM DBSportDataDetail WHERE ssoid=? AND device_unique_id=? AND start_time>=? AND start_time<?",account,device,Long.toString(from),Long.toString(until))) {
            while(c.moveToNext())result.put(c.getLong(0),new long[]{c.getLong(1),c.getLong(2),c.getLong(3),c.getLong(4),c.getLong(5),c.getLong(6),c.getLong(7),c.getLong(8)});
        }
        return result;
    }
    private boolean sameMinute(long[] old,SyncRecord r) {return old!=null&&old[0]==r.end()&&old[1]==r.value()&&old[2]==r.distance()&&old[3]==r.calories()&&old[4]==0&&old[7]==r.mode();}
    private void activityMinutes(List<SyncRecord> records,long from,long until)throws Exception {
        var minutes=records.stream().filter(r->r.kind()==SyncRecord.ACTIVITY_MINUTE).toList();if(minutes.isEmpty())return;
        guard();Map<Long,long[]> old=readActivityMinutes(from,until);Map<Long,SyncRecord> repairs=new HashMap<>();List<SyncRecord> changes=new ArrayList<>();
        for(var r:minutes) {
            long[] previous=old.get(r.start());
            if(previous!=null&&(previous[5]==2||previous[6]==2)){unchanged++;continue;}
            if(sameMinute(previous,r)){unchanged++;continue;}
            changes.add(r);if(previous!=null)repairs.put(r.start(),r);
        }
        // Native merge replaces existing source values only when calories grow. Repair decreases and
        // same-calorie step revisions via the verified Room DAO, then run native merge/stat again.
        if(!repairs.isEmpty())inRoomTransaction(()->{
            Object dao=HostDatabase.call(db.room,"G0");List<?> stored=(List<?>)HostDatabase.call(dao,"g",new Class<?>[]{long.class,long.class,String.class},from,until,account);
            List<Object> updates=new ArrayList<>();
            for(Object row:stored) {
                if(!account.equals(HostDatabase.call(row,"getSsoid"))||!device.equals(HostDatabase.call(row,"getDeviceUniqueId")))continue;
                SyncRecord r=repairs.get(((Number)HostDatabase.call(row,"getStartTimestamp")).longValue());if(r==null)continue;
                if(((Number)HostDatabase.call(row,"getSyncStatus")).intValue()==2||((Number)HostDatabase.call(row,"getDisplay")).intValue()==2)throw new IllegalStateException("ACTIVITY_MINUTE_CHANGED");
                set(row,"setEndTimestamp",r.end());set(row,"setSteps",(int)r.value());set(row,"setDistance",(int)r.distance());set(row,"setCalories",r.calories());set(row,"setSportMode",0);set(row,"setWorkout",r.mode());
                set(row,"setSyncStatus",0);set(row,"setUpdated",1);updates.add(row);
            }
            if(updates.size()!=repairs.size()||((Number)HostDatabase.call(dao,"a",new Class<?>[]{List.class},updates)).intValue()!=updates.size())throw new IllegalStateException("ACTIVITY_MINUTE_UPDATE_FAILED");
        });
        List<Object> pending=new ArrayList<>();
        for(var r:changes) {
            Object row=fresh("SportDataDetail");identity(row);set(row,"setDeviceType","HuaweiWatch");set(row,"setStartTimestamp",r.start());set(row,"setEndTimestamp",r.end());
            set(row,"setSportMode",0);set(row,"setWorkout",r.mode());set(row,"setSteps",(int)r.value());set(row,"setDistance",(int)r.distance());set(row,"setCalories",r.calories());set(row,"setDisplay",1);set(row,"setSyncStatus",0);set(row,"setTimezone",offset(r.start(),r.zone()));pending.add(row);
            if(pending.size()==256){insert(1001,pending);pending.clear();}
        }
        if(!pending.isEmpty())insert(1001,pending);
        Map<Long,long[]> actual=readActivityMinutes(from,until);
        for(var r:minutes){long[] v=actual.get(r.start());if(v!=null&&(v[5]==2||v[6]==2))continue;if(!sameMinute(v,r))throw new IllegalStateException("ACTIVITY_MINUTE_READBACK_MISMATCH");}
        inserted+=changes.size();ProbeLog.info("HEALTH_SYNC_ACTIVITY_MINUTES_VERIFIED count="+minutes.size()+" changed="+changes.size());
    }
    private void verifyActivity(List<SyncRecord> records,long from,long until)throws Exception {
        if(records.stream().noneMatch(r->r.kind()==SyncRecord.ACTIVITY_MINUTE))return;
        guard();int exact=0,additional=0;
        for(var r:records)if(r.kind()==SyncRecord.ACTIVITY) {
            if(!matches(r))throw new IllegalStateException("ACTIVITY_DAY_READBACK_MISMATCH");
            try(Cursor c=db.query("SELECT total_steps,total_distance,total_calories FROM DBSportDataStat WHERE ssoid=? AND date=? AND sport_mode=-2",account,Integer.toString(dateKey(r.start(),r.zone())))) {
                if(!c.moveToFirst()||c.getLong(0)<r.value()||c.getLong(1)<r.distance()||c.getLong(2)<r.calories())throw new IllegalStateException("ACTIVITY_NATIVE_TOTAL_BELOW_SOURCE");
                if(c.getLong(0)==r.value()&&c.getLong(1)==r.distance()&&c.getLong(2)==r.calories())exact++;else additional++;
            }
        }
        Object option=type("com.heytap.databaseengine.option.DataReadOption").getConstructor().newInstance();
        set(option,"setSsoid",account);set(option,"setDataTable",1001);set(option,"setStartTime",from);set(option,"setEndTime",until-1);set(option,"setGroupUnitType",11);set(option,"setReadSportMode",-2);
        Object read=HostDatabase.call(api,"readSportHealthData",new Class<?>[]{option.getClass()},option);
        Object result=HostDatabase.call(HostDatabase.call(read,"timeout",new Class<?>[]{long.class,TimeUnit.class},30L,TimeUnit.SECONDS),"blockingFirst");
        if(((Number)HostDatabase.call(result,"getErrorCode")).intValue()!=0||!(HostDatabase.call(result,"getObj") instanceof List<?> bins)||bins.isEmpty())throw new IllegalStateException("ACTIVITY_CHART_READBACK_EMPTY");
        ProbeLog.info("HEALTH_SYNC_ACTIVITY_CHART_VERIFIED bins="+bins.size()+" exactTotalDays="+exact+" additionalNativeDays="+additional);
    }
    private void ecg(EcgRecord r)throws Exception {
        guard();
        try(Cursor c=db.query("SELECT display FROM DBECGRecord WHERE ssoid=? AND device_unique_id=? AND start_time_stamp=? AND end_time_stamp=?",account,device,Long.toString(r.start()),Long.toString(r.end()))) {
            if(c.moveToFirst()&&c.getInt(0)==2){unchanged++;return;}
        }
        if(ecgMatches(r)){unchanged++;return;}
        try(Cursor c=db.query("SELECT 1 FROM DBECGRecord WHERE ssoid=? AND device_unique_id=? AND start_time_stamp=?",account,device,Long.toString(r.start()))) {if(c.moveToFirst())throw new IllegalStateException("ECG_SOURCE_REVISION_REQUIRES_REVIEW");}
        Object row=fresh("ECGRecord");identity(row);set(row,"setStartTimestamp",r.start());set(row,"setEndTimestamp",r.end());set(row,"setEcgStartTimestamp",r.start());set(row,"setAvgHeartRate",r.averageHeart());set(row,"setData",EcgPayload.encode(r));set(row,"setSyncStatus",0);
        insert(1012,List.of(row));if(!ecgMatches(r))throw new IllegalStateException("ECG_READBACK_MISMATCH");inserted++;
        ProbeLog.info("HEALTH_SYNC_ECG_VERIFIED samples="+r.samples().size());
    }
    private boolean ecgMatches(EcgRecord expected)throws Exception {
        try(Cursor c=db.query("SELECT avg_heart_rate,data,client_data_id FROM DBECGRecord WHERE ssoid=? AND device_unique_id=? AND start_time_stamp=? AND end_time_stamp=?",account,device,Long.toString(expected.start()),Long.toString(expected.end()))) {
            if(!c.moveToFirst())return false;if(c.getInt(0)!=expected.averageHeart()||c.isNull(2)||c.getString(2).isBlank())return false;
            String payload=(String)type("gb.i").getDeclaredMethod("c",String.class).invoke(null,c.getString(1));
            return expected.equals(EcgPayload.decode(payload));
        }
    }
    private void wrist(SyncRecord r) throws Exception {
        guard();long oldEnd=0;
        try(Cursor c=db.query("SELECT value,end_timestamp,confidence,base_line,status,display FROM DBWristTemperature WHERE ssoid=? AND data_client=? AND start_timestamp=?",
                account,device,Long.toString(r.start()))) {
            if(c.moveToFirst()) {
                if(c.getInt(5)!=1){unchanged++;return;}
                if(c.getInt(0)==r.value()&&c.getLong(1)==r.end()&&c.getInt(2)==0&&c.getInt(3)==0&&c.getInt(4)==0){unchanged++;return;}
                if(c.getInt(2)!=0||c.getInt(3)!=0||c.getInt(4)!=0)throw new IllegalStateException("WRIST_NATIVE_METADATA_CHANGED");
                oldEnd=c.getLong(1);
            }
        }
        if(oldEnd>0) {
            long bound=Math.max(oldEnd,r.end());
            inRoomTransaction(()->{
                // AppDatabase.d1 -> ic.a / a41.d case20; g reads source rows, k updates via cc.w(20).
                Object dao=HostDatabase.call(db.room,"d1");
                List<?> rows=(List<?>)HostDatabase.call(dao,"g",new Class<?>[]{long.class,long.class,String.class},r.start(),bound,account);
                List<Object> updates=new ArrayList<>();
                for(Object row:rows)if(account.equals(HostDatabase.call(row,"getSsoid"))&&device.equals(HostDatabase.call(row,"getDataClient"))
                        &&((Number)HostDatabase.call(row,"getStartTimestamp")).longValue()==r.start()) {
                    if(((Number)HostDatabase.call(row,"getDisplay")).intValue()!=1
                            ||((Number)HostDatabase.call(row,"getConfidence")).intValue()!=0
                            ||((Number)HostDatabase.call(row,"getBaseLine")).intValue()!=0
                            ||((Number)HostDatabase.call(row,"getStatus")).intValue()!=0)
                        throw new IllegalStateException("WRIST_NATIVE_METADATA_CHANGED");
                    set(row,"setValue",(int)r.value());set(row,"setEndTimestamp",r.end());set(row,"setSyncStatus",0);updates.add(row);
                }
                if(updates.size()!=1||((Number)HostDatabase.call(dao,"k",new Class<?>[]{ArrayList.class},new ArrayList<>(updates))).intValue()!=1)
                    throw new IllegalStateException("WRIST_UPDATE_FAILED");
            });
        } else {
            Object row=fresh("wristtemperature.WristTemperature");
            set(row,"setSsoid",account);set(row,"setDataClient",device);set(row,"setStartTimestamp",r.start());set(row,"setEndTimestamp",r.end());
            set(row,"setValue",(int)r.value()); // Native 1/100 C. Keep confidence/status/baseLine at their default 0.
            insert(1063,List.of(row));
        }
        try(Cursor c=db.query("SELECT value,confidence,base_line,status,display,end_timestamp FROM DBWristTemperature WHERE ssoid=? AND data_client=? AND start_timestamp=?",
                account,device,Long.toString(r.start()))) {
            if(!c.moveToFirst()||c.getInt(0)!=r.value()||c.getInt(1)!=0||c.getInt(2)!=0||c.getInt(3)!=0||c.getInt(4)!=1||c.getLong(5)!=r.end())
                throw new IllegalStateException("WRIST_READBACK_MISMATCH");
        }
        inserted++;ProbeLog.info("HEALTH_SYNC_WRIST_VERIFIED");
    }
    private void scale(ScaleRecord r) throws Exception {
        guard(); String origin="WatchLink:"+r.source(),id=HuaweiHealthReader.hash("scale:"+origin+":"+r.time()).substring(0,32);
        try(Cursor c=db.query("SELECT weight_id,user_tag_id,deleted FROM DBWeightBodyFatTable WHERE ssoid=? AND device_unique_id=? AND measurement_timestamp=?",
                account,origin,Long.toString(r.time()))) {
            if(c.moveToFirst()) {
                if(!account.equals(c.getString(1)))throw new IllegalStateException("SCALE_MEMBER_CHANGED");
                id=c.getString(0); boolean deleted=c.getInt(2)!=0;
                if(c.moveToNext())throw new IllegalStateException("SCALE_KEY_AMBIGUOUS");
                if(deleted){unchanged++;return;} // Respect user deletions after import.
            }
        }
        if(scaleMatches(r,origin)){unchanged++;return;}
        try(Cursor c=db.query("SELECT 1 FROM DBWeightBodyFatTable WHERE ssoid=? AND user_tag_id=? AND device_unique_id<>? AND measurement_timestamp=? AND deleted=0 LIMIT 1",
                account,account,origin,Long.toString(r.time()))) {
            if(c.moveToFirst())throw new IllegalStateException("SCALE_TIMESTAMP_OWNED_BY_OTHER_DEVICE");
        }
        Object row=fresh("weight.WeightBodyFat");
        set(row,"setSsoid",account);set(row,"setUserTagId",account);set(row,"setSubAccount",1);
        set(row,"setDeviceUniqueId",origin);set(row,"setDeviceName","华为运动健康体重秤");
        set(row,"setWeightId",id);set(row,"setWeight",r.grams());set(row,"setMeasurementTime",r.time());set(row,"setModifiedTime",System.currentTimeMillis());
        // Verified bodyComposition schema v1. Leave source/vendor, impedance and personal profile unset.
        setBoxed(row,"setStandardVersion",Long.class,1L);
        if(r.values().containsKey(2022))set(row,"setBmi",ScaleRecord.decimal(r.values().get(2022)));
        if(r.values().containsKey(2001))setBoxed(row,"setBodyFatRate",Integer.class,(int)Math.round(r.values().get(2001)*100));
        if(r.values().containsKey(2051))set(row,"setHeartRate",ScaleRecord.decimal(r.values().get(2051)));
        set(row,"setBodyCompositionDetail",scaleComposition(r));
        insert(1021,List.of(row));
        if(!scaleMatches(r,origin))throw new IllegalStateException("SCALE_READBACK_MISMATCH");
        inserted++; ProbeLog.info("HEALTH_SYNC_SCALE_VERIFIED fields="+r.values().size());
    }
    private String scaleComposition(ScaleRecord r) throws Exception {
        org.json.JSONArray values=new org.json.JSONArray();
        for(var e:new TreeMap<>(r.values()).entrySet())if(ScaleRecord.metric(e.getKey())>=0)
            values.put(new org.json.JSONObject().put("metricCode",ScaleRecord.metric(e.getKey())).put("value",e.getValue()));
        return new org.json.JSONObject().put("bodyComposition",values).toString();
    }
    private boolean scaleMatches(ScaleRecord r,String origin) throws Exception {
        try(Cursor c=db.query("SELECT weight,bmi,body_fat_rate,body_composition_detail,heart_rate FROM DBWeightBodyFatTable"
                +" WHERE ssoid=? AND user_tag_id=? AND device_unique_id=? AND measurement_timestamp=? AND deleted=0",
                account,account,origin,Long.toString(r.time()))) {
            if(!c.moveToFirst())return false;
            if(!r.grams().equals(c.getString(0)))return false;
            if(r.values().containsKey(2022)&&(c.isNull(1)||Math.abs(Double.parseDouble(c.getString(1))-r.values().get(2022))>0.000001))return false;
            if(r.values().containsKey(2001)&&(c.isNull(2)||c.getInt(2)!=Math.round(r.values().get(2001)*100)))return false;
            if(r.values().containsKey(2051)&&(c.isNull(4)||Double.parseDouble(c.getString(4))!=r.values().get(2051)))return false;
            if(c.isNull(3))return false;
            var parts=new org.json.JSONObject(c.getString(3)).optJSONArray("bodyComposition"); if(parts==null)return false;
            Map<Integer,Double> metrics=new HashMap<>();
            for(int i=0;i<parts.length();i++){var part=parts.getJSONObject(i);metrics.put(part.getInt("metricCode"),part.getDouble("value"));}
            for(var e:r.values().entrySet()) {int metric=ScaleRecord.metric(e.getKey()); if(metric>=0&&(!metrics.containsKey(metric)||Math.abs(metrics.get(metric)-e.getValue())>0.000001))return false;}
            if(c.moveToNext())throw new IllegalStateException("SCALE_KEY_AMBIGUOUS");
            return true;
        }
    }
    private void hrv(List<SyncRecord> records) throws Exception {
        List<HrvStats.Day> days=HrvStats.summarize(records,ZoneId.systemDefault());
        List<Object> pending=new ArrayList<>(); List<SyncRecord> expected=new ArrayList<>();
        for(var r:records) if(r.kind()==SyncRecord.HRV) {
            guard();
            try(Cursor c=db.query("SELECT 1 FROM DBPhysicalMentalStatus WHERE ssoid=? AND data_client<>? AND start_timestamp=? AND display=1 LIMIT 1",account,device,Long.toString(r.start()))) {
                if(c.moveToFirst())throw new IllegalStateException("HRV_TIMESTAMP_OWNED_BY_OTHER_DEVICE");
            }
            if(hrvMatches(r)) { unchanged++; continue; }
            Object row=fresh("physicalMental.PhysicalMentalStatus");
            set(row,"setSsoid",account); set(row,"setDataClient",device); set(row,"setDataCreatedTimestamp",r.start());
            set(row,"setValue",(int)r.value()); set(row,"setType",0); set(row,"setDisplay",1);
            pending.add(row); expected.add(r);
            if(pending.size()==256) { flushHrv(pending,expected); pending.clear(); expected.clear(); }
        }
        if(!pending.isEmpty())flushHrv(pending,expected);
        for(var day:days) {
            guard(); if(hrvDayMatches(day)) { unchanged++; continue; }
            Object row=fresh("physicalMental.PhysicalMentalStat");
            set(row,"setSsoid",account); set(row,"setDataClient",device); set(row,"setDate",day.date());
            set(row,"setAvgHrv",day.average()); set(row,"setMinHrv",day.minimum()); set(row,"setMaxHrv",day.maximum());
            insert(1074,List.of(row));
            if(!hrvDayMatches(day)) {
                // Native merge retains historical extrema; correct only our native row when samples change.
                inRoomTransaction(()-> {
                    Object dao=HostDatabase.call(db.room,"e0");
                    List<?> rows=(List<?>)HostDatabase.call(dao,"F",new Class<?>[]{int.class,String.class},day.date(),account);
                    int owned=0;
                    for(Object old:rows)if(device.equals(HostDatabase.call(old,"getDataClient"))&&account.equals(HostDatabase.call(old,"getSsoid"))) {
                        if(++owned>1)throw new IllegalStateException("HRV_DAY_AMBIGUOUS");
                        set(old,"setAvgHrv",day.average()); set(old,"setMinHrv",day.minimum()); set(old,"setMaxHrv",day.maximum()); set(old,"setSyncStatus",0);
                        if(((Number)HostDatabase.call(dao,"a",new Class<?>[]{List.class},new ArrayList<>(List.of(old)))).intValue()!=1)throw new IllegalStateException("HRV_DAY_UPDATE_FAILED");
                    }
                });
            }
            if(!hrvDayMatches(day))throw new IllegalStateException("HRV_DAY_READBACK_MISMATCH"); inserted++;
        }
        if(!days.isEmpty())ProbeLog.info("HEALTH_SYNC_HRV_VERIFIED days="+days.size());
    }
    private void flushHrv(List<Object> pending,List<SyncRecord> expected) throws Exception {
        insert(1073,pending);
        for(var r:expected)if(!hrvMatches(r))throw new IllegalStateException("HRV_READBACK_MISMATCH");
        inserted+=pending.size();
    }
    private boolean hrvMatches(SyncRecord r) throws Exception {
        try(Cursor c=db.query("SELECT value,stress,stress_state,display FROM DBPhysicalMentalStatus WHERE ssoid=? AND data_client=? AND start_timestamp=? AND type=0",account,device,Long.toString(r.start()))) {
            if(!c.moveToFirst())return false;
            boolean same=c.getLong(0)==r.value()&&c.getInt(1)==0&&c.getInt(2)==0&&c.getInt(3)==1;
            if(c.moveToNext())throw new IllegalStateException("HRV_KEY_AMBIGUOUS"); return same;
        }
    }
    private boolean hrvDayMatches(HrvStats.Day day) throws Exception {
        try(Cursor c=db.query("SELECT avg_hrv,min_hrv,max_hrv,stress_state FROM DBPhysicalMentalStat WHERE ssoid=? AND data_client=? AND date=?",account,device,Integer.toString(day.date()))) {
            return c.moveToFirst()&&c.getInt(0)==day.average()&&c.getInt(1)==day.minimum()&&c.getInt(2)==day.maximum()&&c.getInt(3)==0;
        }
    }
    private void workout(WorkoutRecord r) throws Exception {
        guard(); int mode=WorkoutRecord.mode(r.sourceType());
        // The native merge may hide overlapping records from other devices. Do not enter that path.
        try(Cursor c=db.query("SELECT 1 FROM DBOneTimeSport WHERE ssoid=? AND device_unique_id<>? AND display=1"
                +" AND start_time<? AND end_time>? LIMIT 1",account,device,Long.toString(r.end()+300000),Long.toString(r.start()-300000))) {
            if(c.moveToFirst())throw new IllegalStateException("WORKOUT_OVERLAPS_OTHER_DEVICE");
        }
        org.json.JSONObject metadata=new org.json.JSONObject();
        metadata.put("sportMode",mode); metadata.put("sportName",r.sourceType()==257?"户外步行":"力量训练");
        metadata.put("totalTime",r.duration()); metadata.put("totalCalories",r.calories()); metadata.put("totalDistance",r.distance());
        metadata.put("hasTrackPoint",false);
        if(r.sourceType()==257) {
            metadata.put("totalSteps",r.steps());
            if(r.averagePace()>0)metadata.put("avgPace",r.averagePace());
            if(r.bestPace()>0)metadata.put("bestPace",r.bestPace());
        } else {
            metadata.put("trainedDuration",r.duration()); metadata.put("trainedCalorie",r.calories());
        }
        if(r.averageHeart()>0)metadata.put("avgHeartRate",r.averageHeart());
        if(workoutMatches(r,metadata)) { unchanged++; return; }
        Object row=fresh("OneTimeSport"); identity(row);
        set(row,"setDeviceType","HuaweiWatch"); set(row,"setStartTimestamp",r.start()); set(row,"setEndTimestamp",r.end());
        set(row,"setSportMode",mode); set(row,"setDisplay",1); set(row,"setSyncStatus",0);
        set(row,"setTimezone",offset(r.start(),r.zone()));
        set(row,"setClientDataId",HuaweiHealthReader.hash(device+":"+r.sourceType()+":"+r.start()).substring(0,32));
        set(row,"setMetaData",metadata.toString());
        insert(1004,List.of(row));
        if(!workoutMatches(r,metadata))throw new IllegalStateException("WORKOUT_READBACK_MISMATCH");
        inserted++; ProbeLog.info("HEALTH_SYNC_WORKOUT_WRITTEN mode="+mode);
    }
    private boolean workoutMatches(WorkoutRecord r,org.json.JSONObject expected) throws Exception {
        try(Cursor c=db.query("SELECT end_time,meta_data,display FROM DBOneTimeSport WHERE ssoid=? AND device_unique_id=? AND start_time=? AND sport_mode=?",
                account,device,Long.toString(r.start()),Integer.toString(WorkoutRecord.mode(r.sourceType())))) {
            if(!c.moveToFirst())return false;
            if(c.getLong(0)!=r.end())throw new IllegalStateException("WORKOUT_BOUNDARY_REVISION_UNSUPPORTED");
            if(c.getInt(2)!=1)throw new IllegalStateException("WORKOUT_HIDDEN_BY_USER_OR_NATIVE");
            org.json.JSONObject actual=new org.json.JSONObject(c.getString(1)); boolean same=true;
            for(var keys=expected.keys();keys.hasNext();) { String key=keys.next(); same&=expected.get(key).toString().equals(actual.optString(key)); }
            if(c.moveToNext())throw new IllegalStateException("WORKOUT_KEY_AMBIGUOUS");
            return same;
        }
    }
    private void flush(int table, List<Object> rows, List<SyncRecord> expected) throws Exception {
        insert(table, rows);
        for (SyncRecord r : expected) if (!matches(r)) throw new IllegalStateException("NATIVE_READBACK_MISMATCH");
        inserted += rows.size();
    }
    private static int table(int kind) {
        return switch(kind) { case SyncRecord.HEART -> 1008; case SyncRecord.OXYGEN -> 1014;
            case SyncRecord.STRESS -> 1017; case SyncRecord.ACTIVITY -> 1002; default -> throw new IllegalArgumentException(); };
    }
    private Object model(SyncRecord r) throws Exception {
        Object row = fresh(switch(r.kind()) {
            case SyncRecord.HEART -> "HeartRate";
            case SyncRecord.OXYGEN -> "bloodoxygensaturation.BloodOxygenSaturation";
            case SyncRecord.STRESS -> "stress.Stress";
            case SyncRecord.ACTIVITY -> "SportDataStat";
            default -> throw new IllegalArgumentException();
        });
        identity(row); set(row, "setSyncStatus", 0);
        if (r.kind() == SyncRecord.ACTIVITY) {
            set(row, "setDate", dateKey(r.start(), r.zone())); set(row, "setSportMode", -3);
            set(row, "setTotalSteps", (int)r.value()); set(row, "setTotalDistance", (int)r.distance());
            set(row, "setTotalCalories", r.calories()); set(row, "setTimezone", offset(r.start(), r.zone()));
            set(row, "setUpdateTimestamp", r.end());
        } else {
            set(row, "setDataCreatedTimestamp", r.start()); set(row, "setDisplay", 1);
            String prefix = switch(r.kind()) { case SyncRecord.HEART -> "HeartRate"; case SyncRecord.OXYGEN -> "BloodOxygenSaturation"; default -> "Stress"; };
            set(row, "set" + prefix + "Type", r.mode()); set(row, "set" + prefix + "Value", (int)r.value());
            if (r.kind() == SyncRecord.STRESS) set(row, "setDeviceName", "Huawei via WatchLink");
        }
        return row;
    }
    private boolean matches(SyncRecord r) throws Exception {
        String table, columns, where;
        switch (r.kind()) {
            case SyncRecord.HEART -> { table="DBHeartRate"; columns="heart_rate_value"; where="data_created_timestamp=? AND heart_rate_type=?"; }
            case SyncRecord.OXYGEN -> { table="DBBloodOxygenSaturation"; columns="blood_oxygen_saturation_value"; where="data_created_timestamp=? AND blood_oxygen_saturation_type=?"; }
            case SyncRecord.STRESS -> { table="DBStressTable"; columns="stress_value"; where="data_created_timestamp=? AND stress_type=?"; }
            case SyncRecord.ACTIVITY -> { table="DBSportDataStat"; columns="total_steps,total_distance,total_calories"; where="date=? AND sport_mode=?"; }
            default -> throw new IllegalArgumentException();
        }
        try (Cursor c = db.query("SELECT " + columns + " FROM " + table + " WHERE ssoid=? AND device_unique_id=? AND " + where,
                account, device, Long.toString(r.kind() == SyncRecord.ACTIVITY ? dateKey(r.start(),r.zone()) : r.start()),
                Integer.toString(r.kind() == SyncRecord.ACTIVITY ? -3 : r.mode()))) {
            if (!c.moveToFirst()) return false;
            boolean same = c.getLong(0) == r.value() && (r.kind() != SyncRecord.ACTIVITY || (c.getLong(1)==r.distance() && c.getLong(2)==r.calories()));
            if (c.moveToNext()) throw new IllegalStateException("NATIVE_RECORD_AMBIGUOUS");
            return same;
        }
    }
    private void sleep(List<SleepTimeline.Night> nights,long from,long until) throws Exception {
        reconcileSleepMinutes(nights,from,until);
        Map<Integer,List<SleepTimeline.Night>> days = new TreeMap<>();
        for (var night : nights) days.computeIfAbsent(night.dateKey(), ignored -> new ArrayList<>()).add(night);
        for (var entry : days.entrySet()) {
            guard(); int date = entry.getKey(); List<SleepTimeline.Night> sessions = entry.getValue();
            // Both native day tables have a user/date key, so an existing other wearable owns that day.
            for (String table : List.of("DBSleepDataStatTable", "DBSleepDayStat")) {
                try (Cursor c = db.query("SELECT device_unique_id FROM " + table + " WHERE ssoid=? AND date=?", account, Integer.toString(date))) {
                    while (c.moveToNext()) if (!device.equals(c.getString(0))) throw new IllegalStateException("SLEEP_DAY_OWNED_BY_OTHER_DEVICE");
                }
            }
            List<Object> pending = new ArrayList<>();
            for (var night : sessions) for (SyncRecord stage : night.stages()) {
                if (stage.value() == 6) continue; // Native chart has no honest staged equivalent for unstaged sleep.
                for (long start = stage.start(); start < stage.end(); start += 60000) {
                    long end = Math.min(stage.end(), start+60000);
                    boolean same = false;
                    try (Cursor c = db.query("SELECT end_time,sleep_state,data_version,display FROM DBSleepTable WHERE ssoid=? AND device_unique_id=? AND start_time=? AND sleep_type=0",
                            account, device, Long.toString(start))) {
                        if (c.moveToFirst()) same = c.getLong(0)==end && c.getInt(1)==SleepStages.toOHealth(stage.value()) && c.getInt(2)==11 && c.getInt(3)==1;
                    }
                    if (same) { unchanged++; continue; }
                    if(repairSleepMinute(start,end,SleepStages.toOHealth(stage.value()))) { inserted++; continue; }
                    Object row = fresh("Sleep"); identity(row);
                    set(row,"setStartTimestamp",start); set(row,"setEndTimestamp",end); set(row,"setSleepState",SleepStages.toOHealth(stage.value()));
                    set(row,"setDisplay",1); set(row,"setDataVersion",11); set(row,"setSyncStatus",0);
                    pending.add(row);
                    if (pending.size()==256) { insert(1010,pending); inserted+=pending.size(); pending.clear(); }
                }
            }
            if (!pending.isEmpty()) { insert(1010,pending); inserted+=pending.size(); }
            verifySleepMinutes(sessions);
            writeSleepDay(date,sessions);
        }
    }
    private void reconcileSleepMinutes(List<SleepTimeline.Night> nights,long from,long until) throws Exception {
        Set<Long> expected=new HashSet<>();
        for(var n:nights) for(var r:n.stages()) if(r.value()!=6) for(long t=r.start();t<r.end();t+=60000)expected.add(t);
        inRoomTransaction(()-> {
            Object dao=HostDatabase.call(db.room,"o0");
            List<?> rows=(List<?>)HostDatabase.call(dao,"s0",new Class<?>[]{int.class,String.class,long.class,String.class,long.class},0,account,from-1,device,until);
            List<Object> stale=new ArrayList<>();
            for(Object row:rows) {
                long start=((Number)HostDatabase.call(row,"getStartTimestamp")).longValue();
                if(start<from||start>=until||expected.contains(start)||!account.equals(HostDatabase.call(row,"getSsoid"))
                        ||!device.equals(HostDatabase.call(row,"getDeviceUniqueId"))||((Number)HostDatabase.call(row,"getSleepType")).intValue()!=0
                        ||((Number)HostDatabase.call(row,"getDisplay")).intValue()!=1)continue;
                set(row,"setDisplay",0);set(row,"setSyncStatus",0);set(row,"setUpdated",1);stale.add(row);
            }
            if(!stale.isEmpty()) {
                if(((Number)HostDatabase.call(dao,"a",new Class<?>[]{List.class},stale)).intValue()!=stale.size())throw new IllegalStateException("SLEEP_RECONCILE_FAILED");
                inserted+=stale.size(); ProbeLog.info("HEALTH_SYNC_SLEEP_REVISED count="+stale.size());
            }
        });
    }
    private void writeSleepDay(int date, List<SleepTimeline.Night> sessions) throws Exception {
        StringBuilder plan=new StringBuilder("mapping-v3|");
        for(var n:sessions) {
            plan.append(n.start()).append(':').append(n.end()).append(':').append(n.zone());
            for(var r:n.stages()) plan.append('|').append(r.start()).append(':').append(r.end()).append(':').append(r.value());
        }
        String fingerprint=HuaweiHealthReader.hash(plan.toString()),key=HuaweiHealthReader.hash(account+device)+":"+date;
        boolean planSame=fingerprint.equals(progress.getString(key,""));
        long total=0,deep=0,light=0,rem=0,awake=0; int wakes=0;
        var main = sessions.stream().filter(n -> n.unstagedMs()==0).max(Comparator.comparingLong(SleepTimeline.Night::sleepMinutes)).orElse(null);
        long first=sessions.get(0).start(), last=sessions.get(sessions.size()-1).end(); String zone=sessions.get(0).zone();
        List<Object> fragments = new ArrayList<>(); Object mainModel=null;
        for (var night : sessions) {
            total+=night.sleepMinutes(); deep+=night.deepMs()/60000; light+=night.lightMs()/60000;
            rem+=night.remMs()/60000; awake+=night.awakeMs()/60000; wakes+=wakeCount(night);
            if (night == main) {
                mainModel=fresh("sleepdaystat.SleepMainData"); identity(mainModel); set(mainModel,"setDate",date);
                set(mainModel,"setSleepInTime",night.start()); set(mainModel,"setSleepOutTime",night.end());
                set(mainModel,"setSleep3HoursBeforeTime",night.start()-10800000);
                set(mainModel,"setSleepInTimeMinutesOffset",SleepTimeline.minuteOffset(night.start(),ZoneId.of(zone)));
                set(mainModel,"setSleepOutTimeMinutesOffset",SleepTimeline.minuteOffset(night.end(),ZoneId.of(zone)));
                sleepTotals(mainModel,night); set(mainModel,"setSleepUnitDataList",pieces(night)); set(mainModel,"setSource",1);
            } else {
                Object fragment=type(MODEL+"sleepdaystat.SleepDayFrgData").getConstructor(String.class,String.class,int.class,long.class,long.class,
                        int.class,int.class,int.class,int.class,int.class,int.class,Integer.class,List.class,int.class)
                        .newInstance(account,device,date,night.start(),night.end(),(int)night.sleepMinutes(),(int)(night.deepMs()/60000),
                                (int)(night.lightMs()/60000),(int)(night.remMs()/60000),(int)(night.awakeMs()/60000),wakeCount(night),null,pieces(night),1);
                fragments.add(fragment);
            }
        }
        Object day=type(MODEL+"sleepdaystat.SleepDayStat").getConstructor(String.class,String.class,int.class,long.class,long.class,
                int.class,int.class,int.class,int.class,int.class,int.class,boolean.class,int.class,type(MODEL+"sleepdaystat.SleepMainData"),
                List.class,int.class,int.class,int.class,long.class,long.class)
                .newInstance(account,device,date,first,last,(int)total,(int)deep,(int)light,(int)rem,(int)awake,wakes,false,0,mainModel,fragments,0,1,0,first,last);
        // A timeline fingerprint catches stage corrections that leave the total durations unchanged.
        boolean same=false;
        try (Cursor c=db.query("SELECT sleep_in_timestamp,sleep_out_timestamp,total_sleep_time,total_deep_sleep_time,total_lightly_sleep_time,total_rem_time,total_wake_up_time FROM DBSleepDayStat WHERE ssoid=? AND device_unique_id=? AND date=?",
                account,device,Integer.toString(date))) {
            if(c.moveToFirst()) same=c.getLong(0)==first&&c.getLong(1)==last&&c.getLong(2)==total&&c.getLong(3)==deep&&c.getLong(4)==light&&c.getLong(5)==rem&&c.getLong(6)==awake;
        }
        if (!same || !planSame) { insert(1052,List.of(day)); inserted++; } else unchanged++;
        Object old=type("com.heytap.databaseengineservice.db.table.DBSleepDataStat").getConstructor().newInstance(); identity(old); set(old,"setDate",date); set(old,"setTimezone",offset(first,zone));
        set(old,"setFallAsleep",SleepTimeline.minuteOffset(first,ZoneId.of(zone))); set(old,"setSleepOut",SleepTimeline.minuteOffset(last,ZoneId.of(zone)));
        set(old,"setTotalSleepTime",total); set(old,"setTotalDeepSleepTime",deep); set(old,"setTotalLightlySleepTime",light);
        set(old,"setTotalRemTime",rem); set(old,"setTotalWakeUpTime",awake); set(old,"setSyncStatus",0);
        boolean oldSame=false;
        try(Cursor c=db.query("SELECT total_sleep_time,total_deep_sleep_time,total_lightly_sleep_time,total_rem_time,total_wake_up_time FROM DBSleepDataStatTable WHERE ssoid=? AND device_unique_id=? AND date=?",account,device,Integer.toString(date))) {
            if(c.moveToFirst()) oldSame=c.getLong(0)==total&&c.getLong(1)==deep&&c.getLong(2)==light&&c.getLong(3)==rem&&c.getLong(4)==awake;
        }
        if(!oldSame || !planSame) { writeNativeSleepStat(old,date); inserted++; } else unchanged++;
        for(String table:List.of("DBSleepDayStat","DBSleepDataStatTable")) {
            try(Cursor c=db.query("SELECT total_sleep_time,total_deep_sleep_time,total_lightly_sleep_time,total_rem_time,total_wake_up_time FROM "+table
                    +" WHERE ssoid=? AND device_unique_id=? AND date=?",account,device,Integer.toString(date))) {
                if(!c.moveToFirst()||c.getLong(0)!=total||c.getLong(1)!=deep||c.getLong(2)!=light||c.getLong(3)!=rem||c.getLong(4)!=awake)
                    throw new IllegalStateException("SLEEP_STAT_READBACK_MISMATCH");
            }
        }
        if(!progress.edit().putString(key,fingerprint).commit()) throw new IllegalStateException("PROGRESS_SAVE_FAILED");
    }
    private List<Object> pieces(SleepTimeline.Night night) throws Exception {
        List<Object> pieces=new ArrayList<>();
        for (SyncRecord r:night.stages()) if(r.value()!=6) pieces.add(type(MODEL+"sleepdaystat.SleepPiece")
                .getConstructor(String.class,String.class,long.class,long.class,int.class,boolean.class)
                .newInstance(account,device,r.start(),r.end(),SleepStages.toPiece(r.value()),r.end()==night.end()));
        return pieces;
    }
    private void sleepTotals(Object row,SleepTimeline.Night n) throws Exception {
        set(row,"setTotalSleepTime",(int)n.sleepMinutes()); set(row,"setTotalDeepSleepTime",(int)(n.deepMs()/60000));
        set(row,"setTotalLightlySleepTime",(int)(n.lightMs()/60000)); set(row,"setTotalREMSleepTime",(int)(n.remMs()/60000));
        set(row,"setTotalWakeTime",(int)(n.awakeMs()/60000)); set(row,"setWakeCount",wakeCount(n));
    }
    private static int wakeCount(SleepTimeline.Night night) {
        int count=0; boolean wasAwake=false;
        for(SyncRecord r:night.stages()) { boolean awake=r.value()==2; if(awake&&!wasAwake&&r.start()>night.start()&&r.end()<night.end()) count++; wasAwake=awake; }
        return count;
    }
    private boolean repairSleepMinute(long start,long end,int state) throws Exception {
        guard(); boolean[] repaired={false};
        inRoomTransaction(()-> {
            // bj1.b (classes5.dex), lb.h0: g reads hidden rows too; s0 only reads display=1.
            Object dao=HostDatabase.call(db.room,"o0");
            List<?> rows=(List<?>)HostDatabase.call(dao,"g",new Class<?>[]{long.class,long.class,String.class},start-1,end+60000,account);
            for(Object row:rows) {
                if(!account.equals(HostDatabase.call(row,"getSsoid"))||!device.equals(HostDatabase.call(row,"getDeviceUniqueId"))
                        ||((Number)HostDatabase.call(row,"getStartTimestamp")).longValue()!=start
                        ||((Number)HostDatabase.call(row,"getSleepType")).intValue()!=0) continue;
                if(repaired[0]) throw new IllegalStateException("NATIVE_SLEEP_KEY_AMBIGUOUS");
                set(row,"setEndTimestamp",end); set(row,"setSleepState",state); set(row,"setDataVersion",11);
                set(row,"setDisplay",1); set(row,"setSyncStatus",0); set(row,"setUpdated",1);
                int count=((Number)HostDatabase.call(dao,"a",new Class<?>[]{List.class},new ArrayList<>(List.of(row)))).intValue();
                if(count!=1) throw new IllegalStateException("SLEEP_UPDATE_FAILED");
                repaired[0]=true;
            }
        });
        return repaired[0];
    }
    private void verifySleepMinutes(List<SleepTimeline.Night> sessions) throws Exception {
        for(var n:sessions) {
            Map<Long,long[]> actual=new HashMap<>();
            try(Cursor c=db.query("SELECT start_time,end_time,sleep_state,display FROM DBSleepTable WHERE ssoid=? AND device_unique_id=?"
                    +" AND sleep_type=0 AND start_time>=? AND start_time<?",account,device,Long.toString(n.start()),Long.toString(n.end()))) {
                while(c.moveToNext()) actual.put(c.getLong(0),new long[]{c.getLong(1),c.getLong(2),c.getLong(3)});
            }
            for(SyncRecord r:n.stages()) if(r.value()!=6) for(long start=r.start();start<r.end();start+=60000) {
                long[] row=actual.get(start);
                if(row==null||row[0]!=Math.min(r.end(),start+60000)||row[1]!=SleepStages.toOHealth(r.value())||row[2]!=1)
                    throw new IllegalStateException("SLEEP_STAGE_READBACK_MISMATCH");
            }
        }
    }
    private void writeNativeSleepStat(Object desired,int date) throws Exception {
        guard();
        inRoomTransaction(()-> {
            // The public 1011 API passes preserveOld=true; the native DAO is required for corrections.
            Object dao=HostDatabase.call(db.room,"w0");
            Object row=HostDatabase.call(dao,"w",new Class<?>[]{int.class,String.class},date,account);
            if(row==null) {
                Object process=type("com.heytap.databaseengineservice.store.stat.SleepStatProcess").getConstructor().newInstance();
                HostDatabase.call(process,"stat",new Class<?>[]{List.class,boolean.class},List.of(desired),false);
                return;
            }
            if(!device.equals(HostDatabase.call(row,"getDeviceUniqueId"))) throw new IllegalStateException("SLEEP_DAY_OWNED_BY_OTHER_DEVICE");
            for(String name:List.of("FallAsleep","SleepOut","TotalSleepTime","TotalDeepSleepTime","TotalLightlySleepTime","TotalRemTime","TotalWakeUpTime"))
                set(row,"set"+name,((Number)HostDatabase.call(desired,"get"+name)).longValue());
            set(row,"setTimezone",HostDatabase.call(desired,"getTimezone"));
            setBoxed(row,"setSleepScore",Integer.class,null); setBoxed(row,"setCheckedSleepScore",Integer.class,null);
            set(row,"setSyncStatus",0); set(row,"setUpdated",1);
            if(((Number)HostDatabase.call(dao,"w0",new Class<?>[]{row.getClass()},row)).intValue()!=1)
                throw new IllegalStateException("SLEEP_STAT_UPDATE_FAILED");
        });
    }
    @FunctionalInterface private interface RoomTask { void run() throws Exception; }
    private void inRoomTransaction(RoomTask task) throws Exception {
        Exception[] failure={null};
        HostDatabase.call(db.room,"runInTransaction",new Class<?>[]{Runnable.class},(Runnable)()-> {
            try { task.run(); } catch(Exception e) { failure[0]=e; throw new IllegalStateException("ROOM_SYNC_ABORTED",e); }
        });
        if(failure[0]!=null) throw failure[0];
        guard();
    }
    private void sleepVitals(List<SyncRecord> records,List<SleepTimeline.Night> nights)throws Exception {
        Map<Long,Map<Integer,SyncRecord>> byEnd=new LinkedHashMap<>();
        for(var r:records)if(r.kind()==SyncRecord.BREATH||r.kind()>=SyncRecord.SLEEP_HEART&&r.kind()<=SyncRecord.SLEEP_HRV)byEnd.computeIfAbsent(r.end(),k->new HashMap<>()).put(r.kind(),r);
        for(var entry:byEnd.entrySet()) {
            var v=entry.getValue();SyncRecord hr=v.get(SyncRecord.SLEEP_HEART),oxygen=v.get(SyncRecord.SLEEP_OXYGEN),breath=v.get(SyncRecord.BREATH);
            long[] expected={hr==null?0:hr.value(),hr==null?0:hr.distance(),hr==null?0:hr.calories(),oxygen==null?0:oxygen.value(),breath==null?0:breath.value()};
            if(sleepIndexMatches(entry.getKey(),expected)){unchanged++;continue;}
            Object index=fresh("SleepIndex");identity(index);set(index,"setDataTimestamp",entry.getKey());
            String[] setters={"setAvgSleepHeartRate","setSleepHeartRateRangeLow","setSleepHeartRateRangeHigh","setAvgSleepSpo2","setBasalBreathe"};
            for(int i=0;i<expected.length;i++)if(expected[i]>0)setBoxed(index,setters[i],Integer.class,(int)expected[i]);
            insert(1049,List.of(index));if(!sleepIndexMatches(entry.getKey(),expected))throw new IllegalStateException("SLEEP_VITALS_READBACK_MISMATCH");inserted++;
        }
        // OPPO's day UI displays the main sleep session. Keep naps out of its nightly trend.
        Map<Integer,SleepTimeline.Night> mainNights=new TreeMap<>();
        for(var night:nights)mainNights.merge(night.dateKey(),night,(a,b)->a.sleepMinutes()>=b.sleepMinutes()?a:b);
        for(var night:mainNights.values()) {
            var vital=byEnd.get(night.end());if(vital==null)continue;
            var hr=vital.get(SyncRecord.SLEEP_HEART);if(hr!=null)sleepHeartDay(night.dateKey(),hr);
            var hrv=vital.get(SyncRecord.SLEEP_HRV);if(hrv!=null) {
                if(sleepHrvMatches(night.dateKey(),hrv)){unchanged++;continue;}
                Object row=fresh("physicalMental.PhysicalMentalStat");set(row,"setSsoid",account);set(row,"setDataClient",device);set(row,"setDate",night.dateKey());
                set(row,"setAvgSleepHrv",(int)hrv.value());set(row,"setMinSleepHrv",(int)hrv.distance());set(row,"setMaxSleepHrv",(int)hrv.calories());insert(1074,List.of(row));
                if(!sleepHrvMatches(night.dateKey(),hrv))throw new IllegalStateException("SLEEP_HRV_READBACK_MISMATCH");inserted++;
            }
        }
        if(!byEnd.isEmpty())ProbeLog.info("HEALTH_SYNC_SLEEP_VITALS_VERIFIED sessions="+byEnd.size()+" days="+mainNights.size());
    }
    private boolean sleepIndexMatches(long end,long[] expected)throws Exception {
        try(Cursor c=db.query("SELECT avg_sleep_heart_rate,sleep_heart_rate_range_low,sleep_heart_rate_range_high,avg_sleep_spo2,basal_breathe FROM DBSleepIndex WHERE ssoid=? AND device_unique_id=? AND data_created_timestamp=?",account,device,Long.toString(end))) {
            if(!c.moveToFirst())return false;for(int i=0;i<expected.length;i++)if(c.getLong(i)!=expected[i])return false;return true;
        }
    }
    private boolean sleepHrvMatches(int date,SyncRecord hrv)throws Exception {
        try(Cursor c=db.query("SELECT avg_sleep_hrv,min_sleep_hrv,max_sleep_hrv,base_hrv FROM DBPhysicalMentalStat WHERE ssoid=? AND data_client=? AND date=?",account,device,Integer.toString(date))) {
            return c.moveToFirst()&&c.getLong(0)==hrv.value()&&c.getLong(1)==hrv.distance()&&c.getLong(2)==hrv.calories()&&(c.getLong(3)==0||c.getLong(3)==255);
        }
    }
    private void sleepHeartDay(int date,SyncRecord hr)throws Exception {
        LocalDate day=LocalDate.of(date/10000,date/100%100,date%100);ZoneId zone=ZoneId.of(hr.zone());
        long from=day.atStartOfDay(zone).toInstant().toEpochMilli(),until=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        // 1071 has no source key. Preserve days containing another device's sleep report.
        try(Cursor c=db.query("SELECT 1 FROM DBSleepIndex WHERE ssoid=? AND device_unique_id<>? AND data_created_timestamp>=? AND data_created_timestamp<? LIMIT 1",account,device,Long.toString(from),Long.toString(until))) {if(c.moveToFirst())return;}
        if(sleepHeartMatches(date,hr)){unchanged++;return;}
        // Native StatSleepHeartRate treats a missing baseline (0) as an abnormal threshold.
        // Write the verified native DAO row with an absent baseline and no invented warning.
        inRoomTransaction(()->{
            Object dao=HostDatabase.call(db.room,"s0");Object row=type("com.heytap.databaseengineservice.db.table.newsleep.DBSleepHeartRateStat").getConstructor().newInstance();
            set(row,"setSsoid",account);set(row,"setDate",date);set(row,"setAvgSleepHeartRate",(int)hr.value());set(row,"setMinHeartRate",(int)hr.distance());set(row,"setMaxHeartRate",(int)hr.calories());
            set(row,"setSyncStatus",0);set(row,"setModifiedTimestamp",((Number)HostDatabase.call(dao,"b",new Class<?>[]{String.class},account)).longValue());HostDatabase.call(dao,"e",new Class<?>[]{List.class},List.of(row));
        });
        if(!sleepHeartMatches(date,hr))throw new IllegalStateException("SLEEP_HEART_DAY_READBACK_MISMATCH");inserted++;
    }
    private boolean sleepHeartMatches(int date,SyncRecord hr)throws Exception {
        try(Cursor c=db.query("SELECT avg_sleep_heart_rate,min_hr,max_hr,reasonable_range_low,reasonable_range_high,warning_number FROM DBSleepHeartRateStat WHERE ssoid=? AND date=?",account,Integer.toString(date))) {
            return c.moveToFirst()&&c.getLong(0)==hr.value()&&c.getLong(1)==hr.distance()&&c.getLong(2)==hr.calories()&&c.getLong(3)==0&&c.getLong(4)==0&&c.getLong(5)==0;
        }
    }
    private void insert(int table,List<Object> rows) throws Exception {
        guard(); Object option=type("com.heytap.databaseengine.option.DataInsertOption").getConstructor().newInstance();
        set(option,"setDataTable",table); set(option,"setDatas",new ArrayList<>(rows));
        Object observable=HostDatabase.call(api,"insertSportHealthData",new Class<?>[]{option.getClass()},option);
        Object limited=HostDatabase.call(observable,"timeout",new Class<?>[]{long.class,TimeUnit.class},30L,TimeUnit.SECONDS);
        Object result=HostDatabase.call(limited,"blockingFirst");
        if(((Number)HostDatabase.call(result,"getErrorCode")).intValue()!=0) throw new IllegalStateException("NATIVE_INSERT_FAILED");
        guard();
    }
    private Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name,false,loader); }
    private Object fresh(String model) throws Exception { return type(MODEL+model).getConstructor().newInstance(); }
    private void identity(Object row) throws Exception { set(row,"setSsoid",account); set(row,"setDeviceUniqueId",device); }
    private static void set(Object object,String method,Object value) throws Exception {
        Class<?> parameter=value instanceof Integer?int.class:value instanceof Long?long.class:value instanceof String?String.class:value instanceof List?List.class:value.getClass();
        setBoxed(object,method,parameter,value);
    }
    private static void setBoxed(Object object,String method,Class<?> parameter,Object value) throws Exception { HostDatabase.call(object,method,new Class<?>[]{parameter},value); }
    private static int dateKey(long timestamp,String zone) { LocalDate d=Instant.ofEpochMilli(timestamp).atZone(ZoneId.of(zone)).toLocalDate(); return d.getYear()*10000+d.getMonthValue()*100+d.getDayOfMonth(); }
    private static String offset(long timestamp,String zone) { return DateTimeFormatter.ofPattern("xx").format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.of(zone))); }
}
