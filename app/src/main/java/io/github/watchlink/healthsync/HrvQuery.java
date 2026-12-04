package io.github.watchlink.healthsync;

/** Applied only to the native HRV repository's marked aggregate read, retaining all account bindings. */
public final class HrvQuery {
    public static final String FILTER="ssoid = ? and stress_state > 0 and date between ? and ?";
    public static String includeImports(String filter) {
        if(!FILTER.equals(filter))throw new IllegalArgumentException("HRV_QUERY_CONTRACT");
        return "ssoid = ? and (stress_state > 0 or (data_client GLOB 'WatchLink:*' and length(data_client)=74"
                +" and substr(data_client,11) NOT GLOB '*[^0-9a-f]*' and avg_hrv > 0)) and date between ? and ?";
    }
    private HrvQuery() {}
}
