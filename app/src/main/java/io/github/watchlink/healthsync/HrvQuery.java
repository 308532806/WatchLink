package io.github.watchlink.healthsync;

/** Applied only to the native HRV repository's marked aggregate read, retaining all account bindings. */
public final class HrvQuery {
    public static final String OWN="data_client GLOB 'WatchLink:*' and length(data_client)=74 and substr(data_client,11) NOT GLOB '*[^0-9a-f]*'";
    public static final String FILTER="ssoid = ? and stress_state > 0 and date between ? and ?";
    public static String includeImports(String filter) {
        if(!FILTER.equals(filter))throw new IllegalArgumentException("HRV_QUERY_CONTRACT");
        return "ssoid = ? and (stress_state > 0 or ("+OWN+" and (avg_hrv > 0 or (avg_sleep_hrv > 0 and avg_sleep_hrv <= 200)))) and date between ? and ?";
    }
    public static String onlyImportedSleep(){return "ssoid = ? and ("+OWN+") and avg_sleep_hrv > 0 and avg_sleep_hrv <= 200 and date between ? and ?";}
    private static final java.util.regex.Pattern STRESS=java.util.regex.Pattern.compile("(?<![\\w.])stress_state\\s*>\\s*0",java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern CONFIDENCE=java.util.regex.Pattern.compile("(?<![\\w.])confidence\\s*>\\s*0",java.util.regex.Pattern.CASE_INSENSITIVE);
    public static String adaptSql(String sql,boolean hrv,boolean wrist) {
        if(sql==null||sql.length()>65536||!sql.stripLeading().toLowerCase(java.util.Locale.ROOT).startsWith("select ")||sql.contains(OWN)||!sql.toLowerCase(java.util.Locale.ROOT).contains("ssoid"))return sql;
        if(CloudPolicy.isUpload(sql))return sql;
        if(hrv&&sql.matches("(?is).*\\bfrom\\s+DBPhysicalMentalStat\\b.*"))return STRESS.matcher(sql).replaceAll("(stress_state > 0 or ("+OWN+" and display=1 and sync_status!=2 and ((avg_hrv>0 and avg_hrv<=200) or (avg_sleep_hrv>0 and avg_sleep_hrv<=200))))");
        if(wrist&&sql.matches("(?is).*\\bfrom\\s+DBWristTemperatureStat\\b.*"))return CONFIDENCE.matcher(sql).replaceAll("(confidence > 0 or ("+OWN+" and value between 2000 and 4200 and day_baseline_value between 2000 and 4200 and sync_status!=2))");
        return sql;
    }
    private HrvQuery() {}
}
