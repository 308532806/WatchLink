package io.github.watchlink.healthsync;

import java.util.*;

/** Display-only excerpt. Stored samples and the 30-second detail waveform remain untouched. */
public final class EcgPreview {
    public record Point(float seconds,float millivolts){}
    public record Window(float from,float until,float limit,List<Point> points){}
    public static float end(float widthDp){return widthDp>=600?6f:3.5f;}
    public static Window prepare(List<Float> source,int rate,float widthDp){
        if(rate<=0)throw new IllegalArgumentException("ECG_RATE");
        float until=end(widthDp);int first=Math.min(source.size(),rate),last=Math.min(source.size(),(int)(until*rate)+1);
        float[] segment=new float[Math.max(0,last-first)];
        for(int i=0;i<segment.length;i++){float value=source.get(first+i)/1_000_000f;if(!Float.isFinite(value))throw new IllegalArgumentException("ECG_NONFINITE");segment[i]=value;}
        float[] sorted=segment.clone();Arrays.sort(sorted);int n=sorted.length;
        float median=n==0?0:n%2==0?(sorted[n/2-1]+sorted[n/2])/2:sorted[n/2];
        float[] abs=new float[n];List<Point> points=new ArrayList<>();
        for(int i=0;i<n;i++){float v=segment[i]-median;abs[i]=Math.abs(v);points.add(new Point((first+i)/(float)rate,v));}Arrays.sort(abs);
        float p99=n==0?0:abs[Math.max(0,(int)Math.ceil(n*.99)-1)];
        return new Window(1f,until,Math.max(.75f,Math.min(2f,p99*1.25f)),List.copyOf(points));
    }
    private EcgPreview(){}
}
