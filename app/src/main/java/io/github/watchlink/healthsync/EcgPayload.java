package io.github.watchlink.healthsync;

import java.util.ArrayList;
import org.json.*;

/** Opaque extension in native 1012. An unmodified OHealth renderer sees no ADC samples. */
public final class EcgPayload {
    private static final String KEY="watchlink_ecg_v1";
    public static String encode(EcgRecord r)throws JSONException {
        JSONObject data=new JSONObject();data.put("rate",EcgRecord.RATE);data.put("unit","nV");data.put("start",r.start());data.put("end",r.end());data.put("averageHeart",r.averageHeart());
        data.put("sourceVersion",r.sourceVersion());data.put("sourceResult",r.sourceResult());data.put("samples",new JSONArray(r.samples()));
        return new JSONObject().put("ecg","").put(KEY,data).toString();
    }
    public static EcgRecord decode(String json)throws JSONException {
        if(json==null||json.length()>2*1024*1024)throw new JSONException("ECG_PAYLOAD_LIMIT");
        JSONObject value=new JSONObject(json).getJSONObject(KEY);if(value.getInt("rate")!=EcgRecord.RATE||!value.getString("unit").equals("nV"))throw new JSONException("ECG_RATE");
        JSONArray data=value.getJSONArray("samples");if(data.length()!=EcgRecord.SAMPLES)throw new JSONException("ECG_SAMPLES");ArrayList<Float> samples=new ArrayList<>(data.length());
        for(int i=0;i<data.length();i++)samples.add((float)data.getDouble(i));
        return new EcgRecord(value.getLong("start"),value.getLong("end"),value.getInt("averageHeart"),samples,value.getString("sourceVersion"),value.getLong("sourceResult"));
    }
    private EcgPayload(){}
}
