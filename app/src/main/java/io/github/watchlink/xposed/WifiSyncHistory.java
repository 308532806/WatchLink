package io.github.watchlink.xposed;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

/** Stores only confirmed fingerprints across process restarts. Unconfirmed sends coalesce in RAM. */
final class WifiSyncHistory {
    static final long UNCONFIRMED_COOLDOWN_MS = 60_000L;
    private static final int LIMIT = 256;

    private final LinkedHashSet<String> confirmed = new LinkedHashSet<>();
    private record Attempt(long elapsed, boolean observerAvailable) {}
    private final LinkedHashMap<String, Attempt> unconfirmed = new LinkedHashMap<>();

    WifiSyncHistory(String confirmedHistory) {
        if (confirmedHistory != null) {
            for (String fingerprint : confirmedHistory.split("\n")) {
                if (fingerprint.matches("[0-9a-f]{64}")) confirmed.add(fingerprint);
                if (confirmed.size() >= LIMIT) break;
            }
        }
    }

    synchronized int confirmedCount() { return confirmed.size(); }

    synchronized boolean confirmed(String fingerprint) { return confirmed.contains(fingerprint); }

    synchronized boolean recentlySent(String fingerprint, long nowElapsed, boolean observerAvailable) {
        Attempt sent = unconfirmed.get(fingerprint);
        if (sent == null || (observerAvailable && !sent.observerAvailable())) return false;
        long age = nowElapsed - sent.elapsed();
        return age >= 0 && age < UNCONFIRMED_COOLDOWN_MS;
    }

    synchronized void sentWithoutAck(String fingerprint, long nowElapsed, boolean observerAvailable) {
        unconfirmed.remove(fingerprint);
        unconfirmed.put(fingerprint, new Attempt(nowElapsed, observerAvailable));
        if (unconfirmed.size() > LIMIT) unconfirmed.remove(unconfirmed.keySet().iterator().next());
    }

    synchronized String confirm(String fingerprint) {
        unconfirmed.remove(fingerprint);
        confirmed.remove(fingerprint);
        confirmed.add(fingerprint);
        if (confirmed.size() > LIMIT) {
            Iterator<String> oldest = confirmed.iterator();
            oldest.next();
            oldest.remove();
        }
        return String.join("\n", confirmed);
    }
}
