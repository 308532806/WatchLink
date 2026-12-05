package io.github.watchlink.setup;
import java.util.Set;
/** External navigation can open settings only; never performs an action. */
public final class SettingsPageRoute {
 public static final String EXTRA="io.github.watchlink.EXTRA_TARGET_PAGE";
 private static final Set<String> ALLOWED=Set.of("REMINDERS","LIVE","NOTIFICATIONS","SLEEP","HEALTH_SYNC","MY_DEVICES","BATTERY");
 public static String accept(String value){return value!=null&&ALLOWED.contains(value)?value:null;}
 private SettingsPageRoute(){}
}
