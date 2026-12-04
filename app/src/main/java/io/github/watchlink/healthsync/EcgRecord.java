package io.github.watchlink.healthsync;

import java.util.List;

/** Complete 30-second Huawei ECG, separate from PPG, RRI and thumbnail sequences. */
public record EcgRecord(long start,long end,int averageHeart,List<Float> samples,String sourceVersion,long sourceResult) {
    public static final int RATE=500, SAMPLES=15000;
    public EcgRecord {
        if(start<=0||end-start!=30000||averageHeart<1||averageHeart>250||samples==null||samples.size()!=SAMPLES
                ||sourceVersion==null||sourceVersion.length()>64||!sourceVersion.matches("[0-9A-Za-z._-]*")
                ||!List.of(0L,1L,2L,4L,8L,16L,32L,64L,128L).contains(sourceResult))throw new IllegalArgumentException("ECG_CONTRACT");
        samples=List.copyOf(samples);
        for(float value:samples)if(!Float.isFinite(value))throw new IllegalArgumentException("ECG_NONFINITE");
    }
    // Huawei ECG H5: 700009 detail_data is used unchanged on a +/-2e6 axis.
    // Its 40 mm grid and 10 mm/mV calibration establish 1e6 source units per mV.
    public float millivolts(int sample){return samples.get(sample)/1_000_000f;}
    public float seconds(int sample){if(sample<0||sample>=samples.size())throw new IndexOutOfBoundsException();return sample/(float)RATE;}
    @Override public String toString(){return "EcgRecord(samples="+samples.size()+")";}
}
