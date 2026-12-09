package io.github.watchlink.validation;

import io.github.watchlink.alarm.probe.DeviceToken;
import io.github.watchlink.alarm.probe.NativeUuid;

/** Verified current Clock occurrence metadata. Never puts raw alarm IDs or labels into logs. */
public final class PhoneRingWire {
    public static final long MAX_AGE = 15_000L;

    public record Event(String key, boolean ringing, long at, long elapsed,
                        int snoozeMinutes, int wireSnoozeMinutes) {
        public Event {
            if (key == null || !key.matches("[0-9a-f]{64}") || at <= 0 || elapsed < 0
                    || (snoozeMinutes != 0 && !validSnooze(snoozeMinutes))
                    || (wireSnoozeMinutes != snoozeMinutes
                        && (!ringing || snoozeMinutes != 0 || !validSnooze(wireSnoozeMinutes))))
                throw new IllegalArgumentException("PHONE_OCCURRENCE_INVALID");
        }

        public Event(String key, boolean ringing, long at, long elapsed, int snoozeMinutes) {
            this(key, ringing, at, elapsed, snoozeMinutes, snoozeMinutes);
        }

        public static Event ring(String key, long at, long elapsed, int snoozes, int configured,
                                 Boolean nativeAllowsSnooze) {
            if (nativeAllowsSnooze == null || !validSnooze(configured))
                return new Event(key, true, at, elapsed, 0);
            int authorized = nativeAllowsSnooze ? configured : 0;
            // Preserve the configured interval on repeat OPEN frames, even when no further snooze is available.
            return new Event(key, true, at, elapsed, authorized, snoozes > 0 ? configured : authorized);
        }

        public boolean allowsAction(String action) {
            return ringing && ("DISMISS".equals(action) || ("SNOOZE".equals(action) && snoozeMinutes > 0));
        }

        @Override public String toString() { return ringing ? "ClockRing" : "ClockEnd"; }

        public boolean fresh(long wall, long monotonic) {
            return PhoneRingWire.fresh(at, elapsed, wall, monotonic);
        }
    }

    public static boolean fresh(long at, long elapsed, long now, long monotonic) {
        return at > 0 && elapsed >= 0 && at <= now && now - at < MAX_AGE
                && elapsed <= monotonic && monotonic - elapsed < MAX_AGE;
    }

    public static boolean validSnooze(int minutes) {
        return minutes >= 5 && minutes <= 30 && minutes % 5 == 0;
    }

    public static String occurrence(String uuid, long parent, long schedule, long time, int snoozes) throws Exception {
        String normalized = NativeUuid.normalize(uuid);
        if (normalized == null || parent <= 0 || schedule <= 0 || time <= 0 || snoozes < 0)
            throw new IllegalArgumentException("PHONE_OCCURRENCE_ID");
        return DeviceToken.of("clock-ring/v1/" + normalized + "/" + parent + "/" + schedule + "/" + time + "/" + snoozes);
    }

    private PhoneRingWire() {}
}
