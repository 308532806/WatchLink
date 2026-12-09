package io.github.watchlink.healthsync;

import android.content.SharedPreferences;

/** Source equality says nothing about rows in the independently writable target database. */
public record SyncWindowCheckpoint(String digest, long sourceChecked, long targetVerified) {
    private static final long TARGET_CHECK_INTERVAL_MS = 86_400_000L;

    public static SyncWindowCheckpoint read(SharedPreferences prefs, String key) {
        return new SyncWindowCheckpoint(prefs.getString(key, ""), prefs.getLong(key + ":sourceChecked", 0),
                prefs.getLong(key + ":targetVerified", 0));
    }

    public String knownForPull(long now) {
        return targetVerified > 0 && targetVerified <= now && now - targetVerified < TARGET_CHECK_INTERVAL_MS
                ? digest : "";
    }

    public SyncWindowCheckpoint unchangedAt(long now) {
        return new SyncWindowCheckpoint(digest, now, targetVerified);
    }

    public static SyncWindowCheckpoint verified(String digest, long now) {
        return new SyncWindowCheckpoint(digest, now, now);
    }

    public void save(SharedPreferences prefs, String key) {
        prefs.edit().putString(key, digest).putLong(key + ":sourceChecked", sourceChecked)
                .putLong(key + ":targetVerified", targetVerified).apply();
    }
}
