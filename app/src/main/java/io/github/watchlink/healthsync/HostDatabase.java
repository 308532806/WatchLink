package io.github.watchlink.healthsync;

import android.content.Context;
import android.database.Cursor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Uses the host's initialized database and defining ClassLoader; never opens private files. */
public final class HostDatabase {
    public final Object database;
    public final Object room;

    private HostDatabase(Object database) {
        this(database,null);
    }
    private HostDatabase(Object database,Object room) {
        if (database == null) throw new IllegalStateException("DATABASE_NOT_READY");
        this.database = database;
        this.room=room;
    }

    public static HostDatabase huawei(ClassLoader loader) throws Exception {
        Class<?> type = Class.forName("com.huawei.hihealthservice.db.helper.HiHealthDBHelper", false, loader);
        Object helper = singleton(type, null);
        return new HostDatabase(call(helper, "getWritableDatabase"));
    }

    public static HostDatabase ohealth(ClassLoader loader, Context app) throws Exception {
        Class<?> type = Class.forName("com.heytap.databaseengineservice.db.AppDatabase", false, loader);
        Object room = singleton(type, app);
        return new HostDatabase(call(call(room, "getOpenHelper"), "getWritableDatabase"),room);
    }

    private static Object singleton(Class<?> type, Context app) throws Exception {
        Method found = null;
        for (Method m : type.getDeclaredMethods()) {
            boolean parameters = app == null ? m.getParameterCount() == 0
                    : java.util.Arrays.equals(m.getParameterTypes(), new Class<?>[]{Context.class});
            if (Modifier.isStatic(m.getModifiers()) && Modifier.isPublic(m.getModifiers())
                    && m.getReturnType() == type && parameters) {
                if (found != null) throw new IllegalStateException("AMBIGUOUS_DATABASE_FACTORY");
                found = m;
            }
        }
        if (found == null) throw new IllegalStateException("DATABASE_FACTORY_MISSING");
        return app == null ? found.invoke(null) : found.invoke(null, app);
    }

    public Cursor query(String sql, String... args) throws Exception {
        try {
            return (Cursor) call(database, "rawQuery", new Class<?>[]{String.class, String[].class}, sql, args);
        } catch (NoSuchMethodException missing) {
            return (Cursor) call(database, "query", new Class<?>[]{String.class, Object[].class}, sql, args);
        }
    }

    /** Parameterized changes are used only for source-owned correction rows, within Room's transaction. */
    public int execute(String sql,Object... args)throws Exception {
        call(database,"execSQL",new Class<?>[]{String.class,Object[].class},sql,args);
        try(Cursor c=query("SELECT changes()")){return c.moveToFirst()?c.getInt(0):0;}
    }
    public int update(String table,java.util.Map<String,?> values,String where,Object... args)throws Exception {
        if(!table.matches("DB[A-Za-z0-9_]+")||values.isEmpty())throw new IllegalArgumentException("INVALID_TABLE");
        java.util.Set<String> columns=new java.util.HashSet<>();
        try(Cursor c=query("PRAGMA table_info("+table+")")){while(c.moveToNext())columns.add(c.getString(1));}
        if(!columns.containsAll(values.keySet()))throw new IllegalStateException("TARGET_SCHEMA_CHANGED");
        java.util.List<Object> parameters=new java.util.ArrayList<>(values.values());java.util.Collections.addAll(parameters,args);
        return execute("UPDATE "+table+" SET "+String.join(",",values.keySet().stream().map(k->k+"=?").collect(java.util.stream.Collectors.toList()))+" WHERE "+where,parameters.toArray());
    }

    public static Object call(Object target, String method) throws Exception {
        return call(target, method, new Class<?>[0]);
    }

    public static Object call(Object target, String method, Class<?>[] types, Object... args) throws Exception {
        Method m = target.getClass().getMethod(method, types);
        m.setAccessible(true);
        return m.invoke(target, args);
    }
}
