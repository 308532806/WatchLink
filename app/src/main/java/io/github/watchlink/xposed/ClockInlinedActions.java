package io.github.watchlink.xposed;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;

/** Verifies reviewed Clock builds with inlined schedule setters on the cold DEX worker. */
final class ClockInlinedActions {
    private record ReviewedApk(String occurrence, long size, String sha256) {}
    private static final List<ReviewedApk> REVIEWED = List.of(
            new ReviewedApk("Lr7;", 30_809_237, "57d7d9e6ee042b3280cb80f9af51943a8145cf3a2cf883ec6af01da44397ec18"), // 17.8.0
            new ReviewedApk("Lt7;", 45_734_461, "5400e27d33ea9bc9c5700886c8629e69bd75e408dfa3ef34cf57de914735d533")); // 17.9.10
    private static final String MANAGER = "Lcom/oplus/alarmclock/alarmclock/AlarmStateManager;";
    private static final String CONTEXT = "Landroid/content/Context;";
    static final String DISMISS = "q";
    static final String SNOOZE = "u";

    static boolean verified(String[] sources, ClassDef manager, String occurrence, String stop,
                            FieldReference schedule, FieldReference snoozes, FieldReference state,
                            FieldReference time, String canSnooze) {
        try {
            if (!"j".equals(stop) || !"f".equals(canSnooze) || !MANAGER.equals(manager.getType())
                    || !field(schedule, occurrence, "c", "J") || !field(snoozes, occurrence, "n", "I")
                    || !field(state, occurrence, "o", "I") || !field(time, occurrence, "j", "J")
                    || !reviewedApk(sources, occurrence)) return false;
            return transition(manager, "A", occurrence) != null && transition(manager, SNOOZE, occurrence) != null
                    && transition(manager, DISMISS, occurrence) != null;
        } catch (RuntimeException | LinkageError unreadable) {
            // Native control is optional; a failed action check must preserve forward ringing.
            return false;
        }
    }

    static boolean reviewedApk(String[] sources, String occurrence) {
        if (sources == null || sources.length != 1 || sources[0] == null) return false;
        File apk = new File(sources[0]);
        for (ReviewedApk build : REVIEWED) {
            if (build.occurrence().equals(occurrence) && build.size() == apk.length()) {
                return matchesDigest(apk, build.sha256());
            }
        }
        return false;
    }

    private static boolean matchesDigest(File apk, String expected) {
        try (FileInputStream stream = new FileInputStream(apk)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = stream.read(buffer)) != -1) digest.update(buffer, 0, count);
            return expected.equals(String.format(Locale.ROOT, "%064x", new BigInteger(1, digest.digest())));
        } catch (IOException | NoSuchAlgorithmException | SecurityException unreadable) {
            return false;
        }
    }

    private static boolean field(FieldReference field, String occurrence, String name, String type) {
        return field != null && field.getDefiningClass().equals(occurrence) && name.equals(field.getName())
                && type.equals(field.getType());
    }

    static Method transition(ClassDef manager, String name, String occurrence) {
        Method result = null;
        for (Method m : manager.getDirectMethods()) {
            if (name.equals(m.getName()) && m.getParameterTypes().equals(List.of(CONTEXT, occurrence))
                    && "V".equals(m.getReturnType()) && AccessFlags.STATIC.isSet(m.getAccessFlags())
                    && AccessFlags.PUBLIC.isSet(m.getAccessFlags()) && m.getImplementation() != null) {
                if (result != null) return null;
                result = m;
            }
        }
        return result;
    }

    private ClockInlinedActions() {}
}
