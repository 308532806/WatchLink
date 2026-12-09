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

/** 17.8.0 inlined the schedule setters and moved the snooze flag across a conditional.
 *  Verify this reviewed binary only, on the cold DEX worker before caching its resolved symbols. */
final class ClockInlinedActions {
    private static final String APK_SHA256 = "57d7d9e6ee042b3280cb80f9af51943a8145cf3a2cf883ec6af01da44397ec18";
    private static final String MANAGER = "Lcom/oplus/alarmclock/alarmclock/AlarmStateManager;";
    private static final String CONTEXT = "Landroid/content/Context;";
    private static final String OCCURRENCE = "Lr7;";
    static final String DISMISS = "q";
    static final String SNOOZE = "u";

    static boolean verified(String[] sources, ClassDef manager, String occurrence, String stop,
                            FieldReference schedule, FieldReference snoozes, FieldReference state,
                            FieldReference time, String canSnooze) {
        try {
            if (!OCCURRENCE.equals(occurrence) || !"j".equals(stop) || !"f".equals(canSnooze)
                    || !field(schedule, "c", "J") || !field(snoozes, "n", "I") || !field(state, "o", "I")
                    || !field(time, "j", "J") || !MANAGER.equals(manager.getType()) || !reviewedApk(sources)) return false;
            return transition(manager, "A") != null && transition(manager, SNOOZE) != null && transition(manager, DISMISS) != null;
        } catch (RuntimeException | LinkageError unreadable) {
            // Native control is optional; a failed action check must preserve forward ringing.
            return false;
        }
    }

    static boolean reviewedApk(String[] sources) {
        if (sources == null || sources.length != 1 || sources[0] == null) return false;
        File apk = new File(sources[0]);
        if (apk.length() != 30_809_237) return false;
        try (FileInputStream stream = new FileInputStream(apk)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = stream.read(buffer)) != -1) digest.update(buffer, 0, count);
            return APK_SHA256.equals(String.format(Locale.ROOT, "%064x", new BigInteger(1, digest.digest())));
        } catch (IOException | NoSuchAlgorithmException | SecurityException unreadable) {
            return false;
        }
    }

    private static boolean field(FieldReference field, String name, String type) {
        return field != null && OCCURRENCE.equals(field.getDefiningClass()) && name.equals(field.getName())
                && type.equals(field.getType());
    }

    static Method transition(ClassDef manager, String name) {
        Method result = null;
        for (Method m : manager.getDirectMethods()) {
            if (name.equals(m.getName()) && m.getParameterTypes().equals(List.of(CONTEXT, OCCURRENCE))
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
