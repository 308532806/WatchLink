package io.github.watchlink.healthsync;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;

/** Independent extension database; no module-owned schema is left in native Room. */
public final class CloudPolicyStore implements AutoCloseable {
    private final SQLiteDatabase db;
    public CloudPolicyStore(Context app){db=app.openOrCreateDatabase("watchlink_cloud_policy_v2.db",0,null);db.enableWriteAheadLogging();try(var c=db.rawQuery("PRAGMA busy_timeout=5000",null)){c.moveToFirst();}
        db.execSQL("CREATE TABLE IF NOT EXISTS exclusions(account TEXT NOT NULL,data_table TEXT NOT NULL,from_time INTEGER NOT NULL,until_time INTEGER NOT NULL,from_date INTEGER NOT NULL,until_date INTEGER NOT NULL,PRIMARY KEY(account,data_table,from_date,until_date,from_time,until_time))");
        db.execSQL("CREATE TABLE IF NOT EXISTS exclusions_source(account TEXT NOT NULL,data_table TEXT NOT NULL,from_time INTEGER NOT NULL,until_time INTEGER NOT NULL,from_date INTEGER NOT NULL,until_date INTEGER NOT NULL,source TEXT NOT NULL,PRIMARY KEY(account,data_table,source,from_date,until_date,from_time,until_time))");
    }
    public boolean migrated(){try(var c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='migration_complete'",null)){if(!c.moveToFirst())return false;}
        try(var c=db.rawQuery("SELECT 1 FROM migration_complete WHERE version=3",null)){return c.moveToFirst();}}
    boolean hasLegacyExclusions() {
        try (var cursor = db.rawQuery("SELECT 1 FROM exclusions LIMIT 1", null)) {
            return cursor.moveToFirst();
        }
    }
    void finishMigration(HostDatabase nativeDb) throws Exception {
        if (migrated()) return;
        // The old ledger kept timestamps but no source time zone. Recover the date actually
        // written by the host, including previously imported standalone evening naps.
        List<CloudPolicy.Range> additions = new ArrayList<>();
        for (var range : read()) {
            if (!range.source().isEmpty()) continue;
            additions.addAll(CloudPolicy.legacyDays(range));
            if (!range.table().equals("DBSleepTable")) continue;
            try (var rows = nativeDb.query("SELECT date,sleep_in_timestamp,sleep_out_timestamp FROM DBSleepDayStat "
                    + "WHERE ssoid=? AND device_unique_id GLOB 'WatchLink:*' AND length(device_unique_id)=74 "
                    + "AND sleep_in_timestamp<=? AND sleep_out_timestamp>=?",
                    range.account(), Long.toString(range.until()), Long.toString(range.from()))) {
                while (rows.moveToNext()) {
                    int day = rows.getInt(0);
                    for (String table : CloudPolicy.SLEEP_DAY_TABLES)
                        additions.add(new CloudPolicy.Range(range.account(), table, rows.getLong(1), rows.getLong(2), day, day));
                }
            }
        }
        if (!additions.isEmpty()) save(additions);
        db.execSQL("CREATE TABLE IF NOT EXISTS migration_complete(version INTEGER)");
        db.execSQL("INSERT INTO migration_complete(version) VALUES(3)");
    }
    public void save(Collection<CloudPolicy.Range> values){db.beginTransaction();try{
        List<CloudPolicy.Range> all=read();all.addAll(values);
        // Rewrite our small external ledger atomically; compaction also upgrades old daily rows.
        db.delete("exclusions",null,null);
        db.delete("exclusions_source",null,null);
        for (var r : CloudPolicy.compact(all)) {
            if (r.source().isEmpty()) db.execSQL("INSERT INTO exclusions VALUES(?,?,?,?,?,?)",
                    new Object[]{r.account(),r.table(),r.from(),r.until(),r.first(),r.last()});
            else db.execSQL("INSERT INTO exclusions_source VALUES(?,?,?,?,?,?,?)",
                    new Object[]{r.account(),r.table(),r.from(),r.until(),r.first(),r.last(),r.source()});
        }
        db.setTransactionSuccessful();}finally{db.endTransaction();}}
    /** Read-only proof. Encrypted/unreadable host databases are unknown, never assumed empty. */
    public static boolean legacyAbsent(Context app){
        for(String name:app.databaseList()){
            if(name.startsWith("watchlink_"))continue;
            // Never hand an encrypted file to framework SQLite, or allow its default
            // corruption handler to delete host files while proving legacy absence.
            try(var file=new java.io.FileInputStream(app.getDatabasePath(name))){byte[] header=new byte[16];if(file.read(header)!=16||!Arrays.equals(header,"SQLite format 3\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII)))return false;}
            catch(java.io.IOException unknown){return false;}
            try(var nativeDb=SQLiteDatabase.openDatabase(app.getDatabasePath(name).getPath(),null,SQLiteDatabase.OPEN_READONLY,ignored->{});
                var c=nativeDb.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{CloudPolicy.LEDGER})){
                if(c.moveToFirst())return false;
            }catch(RuntimeException unknown){return false;}
        }return true;
    }
    public List<CloudPolicy.Range> read(){List<CloudPolicy.Range> out=new ArrayList<>();try(var c=db.rawQuery("SELECT *,'' AS source FROM exclusions UNION ALL SELECT * FROM exclusions_source",null)){while(c.moveToNext())out.add(new CloudPolicy.Range(c.getString(0),c.getString(1),c.getLong(2),c.getLong(3),c.getInt(4),c.getInt(5),c.getString(6)));}return out;}
    public void migrate(HostDatabase nativeDb)throws Exception {
        boolean exists;try(var c=nativeDb.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",CloudPolicy.LEDGER)){exists=c.moveToFirst();}if(!exists)return;
        List<CloudPolicy.Range> old=new ArrayList<>();try(var c=nativeDb.query("SELECT ssoid,data_table,from_time,until_time,from_date,until_date FROM "+CloudPolicy.LEDGER)){while(c.moveToNext())old.add(new CloudPolicy.Range(c.getString(0),c.getString(1),c.getLong(2),c.getLong(3),c.getInt(4),c.getInt(5)));}catch(Exception raced){try(var c=nativeDb.query("SELECT 1 FROM sqlite_master WHERE name=?",CloudPolicy.LEDGER)){if(c.moveToFirst())throw raced;}return;}
        // Existing broad protection cannot safely be narrowed without provenance. Preserve it on migration only.
        save(old);nativeDb.execute("DROP TABLE IF EXISTS "+CloudPolicy.LEDGER);
    }
    @Override public void close(){db.close();}
}
