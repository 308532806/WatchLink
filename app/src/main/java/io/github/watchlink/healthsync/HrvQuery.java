package io.github.watchlink.healthsync;

/** Applied only to the native HRV repository's marked aggregate read, retaining all account bindings. */
public final class HrvQuery {
    private static final String OWN="data_client GLOB 'WatchLink:*' and length(data_client)=74 and substr(data_client,11) NOT GLOB '*[^0-9a-f]*'";
    public static final String FILTER="ssoid = ? and stress_state > 0 and date between ? and ?";
    public static String includeImports(String filter) {
        if(!FILTER.equals(filter))throw new IllegalArgumentException("HRV_QUERY_CONTRACT");
        return "ssoid = ? and (stress_state > 0 or ("+OWN+" and (avg_hrv > 0 or (avg_sleep_hrv > 0 and avg_sleep_hrv <= 200)))) and date between ? and ?";
    }
    public static String onlyImportedSleep(){return "ssoid = ? and ("+OWN+") and avg_sleep_hrv > 0 and avg_sleep_hrv <= 200 and date between ? and ?";}
    private HrvQuery() {}
}
