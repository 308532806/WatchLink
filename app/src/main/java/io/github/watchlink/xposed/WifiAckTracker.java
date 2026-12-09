package io.github.watchlink.xposed;

import io.github.watchlink.alarm.probe.DeviceToken;
import io.github.watchlink.wifi.HuaweiWifiSyncCodec;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/** 1/47 replies name a device but not a network. Leave one outstanding slot per link until its reply or disconnect. */
final class WifiAckTracker {
    private static final String WITHOUT_OBSERVER = "unobserved:";
    private final Set<String> outstanding;
    private final Map<String, Long> generations = new HashMap<>();
    private volatile long latestGeneration;
    private final Predicate<Set<String>> save;
    private String activeDevice;
    private volatile CompletableFuture<HuaweiWifiSyncCodec.Ack> active;
    private volatile boolean needsFrames;
    private boolean closed;

    WifiAckTracker(Set<String> persisted, Predicate<Set<String>> save) {
        outstanding = new HashSet<>(persisted);
        this.save = save;
        updateFrameInterest();
    }

    static String deviceKey(String id) throws Exception {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("MISSING_WIFI_DEVICE");
        return DeviceToken.of(id.toUpperCase(Locale.ROOT));
    }

    synchronized CompletableFuture<HuaweiWifiSyncCodec.Ack> begin(String key) {
        if (closed || active != null || outstanding.contains(key) || outstanding.contains(WITHOUT_OBSERVER + key)) return null;
        outstanding.add(key);
        if (!save.test(new HashSet<>(outstanding))) {
            outstanding.remove(key);
            throw new IllegalStateException("WIFI_PENDING_SAVE_FAILED");
        }
        activeDevice = key;
        active = new CompletableFuture<>();
        generations.put(key, ++latestGeneration);
        needsFrames = true;
        return active;
    }

    /** Any number of unobserved requests may share this link. A single late reply cannot clear them. */
    synchronized void sendingWithoutObserver(String key) {
        if (closed) throw new IllegalStateException("WIFI_ACK_TRACKER_CLOSED");
        String marker = WITHOUT_OBSERVER + key;
        if (outstanding.contains(marker)) return;
        Set<String> next = new HashSet<>(outstanding);
        next.remove(key);
        next.add(marker);
        if (!save.test(next)) throw new IllegalStateException("WIFI_PENDING_SAVE_FAILED");
        outstanding.clear();
        outstanding.addAll(next);
        updateFrameInterest();
    }

    /** Captured in the hook, before queueing the frame on the worker. */
    long latestGeneration() { return latestGeneration; }

    synchronized void received(String key, HuaweiWifiSyncCodec.Ack ack, long atCapture) {
        if (closed || !ack.valid() || generations.getOrDefault(key, 0L) > atCapture
                || !outstanding.remove(key)) return;
        generations.remove(key);
        save.test(new HashSet<>(outstanding));
        updateFrameInterest();
        if (key.equals(activeDevice) && active != null) active.complete(ack);
    }

    interface ConnectedDevices { Set<String> read() throws Exception; }

    synchronized void forgetDisconnected(ConnectedDevices devices) throws Exception {
        if (closed || outstanding.isEmpty()) return;
        Set<String> connected = devices.read();
        if (!outstanding.removeIf(key -> !connected.contains(key.startsWith(WITHOUT_OBSERVER)
                ? key.substring(WITHOUT_OBSERVER.length()) : key))) return;
        generations.keySet().retainAll(outstanding);
        save.test(new HashSet<>(outstanding));
        updateFrameInterest();
        if (active != null && !connected.contains(activeDevice)) active.cancel(false);
    }

    private void updateFrameInterest() {
        needsFrames = outstanding.stream().anyMatch(key -> !key.startsWith(WITHOUT_OBSERVER));
    }

    synchronized void finish(CompletableFuture<HuaweiWifiSyncCodec.Ack> ticket) {
        if (active == ticket) {
            active = null;
            activeDevice = null;
        }
    }

    boolean awaiting() { return active != null; }
    boolean needsFrames() { return needsFrames; }

    synchronized void close() {
        closed = true;
        needsFrames = false;
        if (active != null) active.cancel(false);
        active = null;
        activeDevice = null;
    }
}
