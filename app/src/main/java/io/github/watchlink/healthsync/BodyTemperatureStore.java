package io.github.watchlink.healthsync;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Worker-only extension in OHealth's private storage. Body temperature is not a wrist
 * baseline and has no OHealth 6.11 native upload model, so it stays out of native tables. */
public final class BodyTemperatureStore implements AutoCloseable {
    private static final String FILE="watchlink_temperature_v1.db";
    private final SQLiteDatabase db;
    public record Point(long time,int value) {}
    public BodyTemperatureStore(Context context) {
        if(!HealthSyncConfig.OHEALTH.equals(context.getPackageName()))throw new IllegalArgumentException("TEMPERATURE_HOST");
        db=context.openOrCreateDatabase(FILE,0,null);
        db.enableWriteAheadLogging();
        try(var ignored=db.rawQuery("PRAGMA busy_timeout=5000",null)){ignored.moveToFirst();}
        db.execSQL("CREATE TABLE IF NOT EXISTS body_temperature (account TEXT NOT NULL, source TEXT NOT NULL, timestamp INTEGER NOT NULL, value INTEGER NOT NULL, PRIMARY KEY(account,source,timestamp))");
    }
    public static int centiCelsius(double value) {
        // Transport bounds only; no normal/abnormal classification or temperature inference.
        if(!Double.isFinite(value)||value<=0||value>=100)throw new IllegalArgumentException("BODY_TEMPERATURE_VALUE");
        return BigDecimal.valueOf(value).movePointRight(2).setScale(0,RoundingMode.HALF_UP).intValueExact();
    }
    public boolean put(String account,String source,SyncRecord record) {
        if(account==null||account.isBlank()||!source.matches("WatchLink:[0-9a-f]{64}")||record.kind()!=SyncRecord.BODY_TEMPERATURE)throw new IllegalArgumentException("BODY_TEMPERATURE_IDENTITY");
        String[] key={account,source,Long.toString(record.start())};
        try(var c=db.rawQuery("SELECT value FROM body_temperature WHERE account=? AND source=? AND timestamp=?",key)) {
            if(c.moveToFirst()&&c.getLong(0)==record.value())return false;
        }
        db.execSQL("INSERT OR REPLACE INTO body_temperature(account,source,timestamp,value) VALUES (?,?,?,?)",new Object[]{account,source,record.start(),record.value()});
        try(var c=db.rawQuery("SELECT value FROM body_temperature WHERE account=? AND source=? AND timestamp=?",key)) {
            if(!c.moveToFirst()||c.getLong(0)!=record.value())throw new IllegalStateException("BODY_TEMPERATURE_READBACK_MISMATCH");
        }
        return true;
    }
    public List<Point> read(String account,long from,long until) {
        List<Point> result=new ArrayList<>();
        try(var c=db.rawQuery("SELECT timestamp,value FROM body_temperature WHERE account=? AND timestamp>=? AND timestamp<=? ORDER BY timestamp,source",new String[]{account,Long.toString(from),Long.toString(until)})) {
            while(c.moveToNext())result.add(new Point(c.getLong(0),c.getInt(1)));
        }
        return List.copyOf(result);
    }
    @Override public void close(){db.close();}
}
