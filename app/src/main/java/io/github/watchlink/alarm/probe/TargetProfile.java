package io.github.watchlink.alarm.probe;

/** Scoped host package identities and process names for live alarm and calendar reminders. */
public enum TargetProfile {
    CLOCK("com.coloros.alarmclock"),
    CALENDAR("com.coloros.calendar"),
    HEALTH("com.huawei.health"),
    WIRELESS_SETTINGS("com.oplus.wirelesssettings"),
    UMS("com.oplus.pantanal.ums"),
    MY_DEVICES("com.heytap.mydevices");

    public final String packageName;

    TargetProfile(String packageName) {
        this.packageName = packageName;
    }

    public boolean matchesIdentity(String pkg, int uid, int installedUid) {
        return packageName.equals(pkg) && uid >= 0 && uid == installedUid;
    }

    public static TargetProfile fromPackage(String packageName) {
        for (TargetProfile profile : values()) {
            if (profile.packageName.equals(packageName)) return profile;
        }
        return null;
    }

    /** Process gate shared by hook installation and the owner's API 102 target list. */
    public static boolean hostsModule(String process) {
        if (process == null) return false;
        if (process.equals("com.heytap.health") || process.equals("com.heytap.health:SportDaemonService")) return true;
        if (process.equals("com.android.incallui")) return true;
        if (process.equals(HEALTH.packageName) || process.startsWith(HEALTH.packageName + ":")) return true;
        if (MY_DEVICES.isMyDevicesCardsProcess(process)) return true;
        for (TargetProfile target : values()) {
            if (target.isReminderProcess(process)) return true;
        }
        return false;
    }

    public boolean isAlertSource() {
        return this == CLOCK || this == CALENDAR;
    }

    /** Clock, Calendar, WirelessSettings, and UMS run in main processes; Health handles reminders in :PhoneService. */
    public boolean isReminderProcess(String processName) {
        return (this == HEALTH ? packageName + ":PhoneService" : packageName).equals(processName);
    }

    /** Huawei Health hosts NotificationPushListener in :DaemonService for Channel A promoted live notifications. */
    public boolean isHealthDaemonProcess(String processName) {
        return this == HEALTH && (packageName + ":DaemonService").equals(processName);
    }

    /** ColorOS MyDevices renders DeviceCardHomeActivity and HomeCardView inside :cards. */
    public boolean isMyDevicesCardsProcess(String processName) {
        return this == MY_DEVICES && (packageName + ":cards").equals(processName);
    }
}
