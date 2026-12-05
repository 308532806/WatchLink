package io.github.watchlink.healthsync;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;

/** Independent extension database; no module-owned schema is left in native Room. */
public final class CloudPolicyStore implements AutoCloseable {
    private final SQLiteDatabase db;
    public CloudPolicyStore(Context app){db=app.openOrCreateDatabase("watchlink_cloud_policy_v2.db",0,null);db.enableWriteAheadLogging();try(var c=db.rawQuery("PRAGMA busy_timeout=5000",null)){c.moveToFirst();}
        db.execSQL("CREATE TABLE IF NOT EXISTS exclusions(account TEXT NOT NULL,data_table TEXT NOT NULL,from_time INTEGER NOT NULL,until_time INTEGER NOT NULL,from_date INTEGER NOT NULL,until_date INTEGER NOT NULL,PRIMARY KEY(account,data_table,from_date,until_date,from_time,until_time))");}
    public boolean migrated(){try(var c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='migration_complete'",null)){return c.moveToFirst();}}
    public void finishMigration(){db.execSQL("CREATE TABLE IF NOT EXISTS migration_complete(version INTEGER)");}
    public void save(Collection<CloudPolicy.Range> values){db.beginTransaction();try{
        for(var r:values){long from=r.from(),until=r.until();
            try(var c=db.rawQuery("SELECT MIN(from_time),MAX(until_time) FROM exclusions WHERE account=? AND data_table=? AND from_date=? AND until_date=?",new String[]{r.account(),r.table(),""+r.first(),""+r.last()})){if(c.moveToFirst()&&!c.isNull(0)){from=Math.min(from,c.getLong(0));until=Math.max(until,c.getLong(1));}}
            db.execSQL("DELETE FROM exclusions WHERE account=? AND data_table=? AND from_date=? AND until_date=?",new Object[]{r.account(),r.table(),r.first(),r.last()});
            db.execSQL("INSERT INTO exclusions VALUES(?,?,?,?,?,?)",new Object[]{r.account(),r.table(),from,until,r.first(),r.last()});
        }db.setTransactionSuccessful();}finally{db.endTransaction();}}
    public List<CloudPolicy.Range> read(){List<CloudPolicy.Range> out=new ArrayList<>();try(var c=db.rawQuery("SELECT * FROM exclusions",null)){while(c.moveToNext())out.add(new CloudPolicy.Range(c.getString(0),c.getString(1),c.getLong(2),c.getLong(3),c.getInt(4),c.getInt(5)));}return out;}
    public void migrate(HostDatabase nativeDb)throws Exception {
        boolean exists;try(var c=nativeDb.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",CloudPolicy.LEDGER)){exists=c.moveToFirst();}if(!exists)return;
        List<CloudPolicy.Range> old=new ArrayList<>();try(var c=nativeDb.query("SELECT ssoid,data_table,from_time,until_time,from_date,until_date FROM "+CloudPolicy.LEDGER)){while(c.moveToNext())old.add(new CloudPolicy.Range(c.getString(0),c.getString(1),c.getLong(2),c.getLong(3),c.getInt(4),c.getInt(5)));}catch(Exception raced){try(var c=nativeDb.query("SELECT 1 FROM sqlite_master WHERE name=?",CloudPolicy.LEDGER)){if(c.moveToFirst())throw raced;}return;}
        // Existing broad protection cannot safely be narrowed without provenance. Preserve it on migration only.
        save(old);nativeDb.execute("DROP TABLE IF EXISTS "+CloudPolicy.LEDGER);
    }
    @Override public void close(){db.close();}
}
