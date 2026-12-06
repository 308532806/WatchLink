package io.github.watchlink.xposed;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import io.github.watchlink.healthsync.HostDatabase;
import io.github.watchlink.healthsync.HrvCardData;
import java.lang.reflect.Method;
import java.util.*;

/** Native HRV (milliseconds) chart inside the native home-card layout, without stress scores. */
final class OHealthHrvCardPreview implements AutoCloseable {
    private final ViewGroup frame;
    private final View content, chart;
    private final Class<?> entryType;
    private final Method setEntries;
    private final Map<View,Integer> hidden = new WeakHashMap<>();
    private HrvCardData.Day rendered;

    OHealthHrvCardPreview(View root, ClassLoader loader, Method setEntries, Method setMode) throws Exception {
        this.setEntries=setEntries;
        Context context=root.getContext();
        frame=(ViewGroup)HostDatabase.call(root,"getFrameLayout");
        int layout=context.getResources().getIdentifier("health_hrv_common_card","layout",context.getPackageName());
        int container=context.getResources().getIdentifier("hrv_card_chart","id",context.getPackageName());
        if(layout==0||container==0)throw new IllegalStateException("HRV_CARD_LAYOUT_MISSING");
        content=LayoutInflater.from(context).inflate(layout,frame,false);
        View label=content.findViewById(context.getResources().getIdentifier("tv_target_value","id",context.getPackageName()));
        if(label!=null)label.setVisibility(View.GONE);
        chart=(View)Class.forName("com.heytap.health.hrv.hrv.view.HrvChart",false,loader).getConstructor(Context.class).newInstance(context);
        setMode.invoke(chart,true,false);
        entryType=Class.forName("com.heytap.health.core.widget.charts.data.TimeStampedData",false,loader);
        ((ViewGroup)content.findViewById(container)).addView(chart,new ViewGroup.LayoutParams(-1,-1));
        for(String axis:List.of("getXAxis","getAxisLeft","getAxisRight"))
            HostDatabase.call(HostDatabase.call(chart,axis),"setEnabled",new Class<?>[]{boolean.class},false);
        for(String option:List.of("setTouchEnabled","setDrawMarkers","setDrawBorders","setDrawGridBackground"))
            HostDatabase.call(chart,option,new Class<?>[]{boolean.class},false);
        HostDatabase.call(chart,"setNoDataText",new Class<?>[]{String.class},"");
        HostDatabase.call(chart,"setLineStrokeWidth",new Class<?>[]{float.class},1.5f);
        // Match HrvDayViewPager, not HrvChart's 24-minute/glucose-section defaults.
        HostDatabase.call(chart,"setSectionDraw",new Class<?>[]{boolean.class},false);
        HostDatabase.call(chart,"setMaskColor",new Class<?>[]{int.class},0);
        HostDatabase.call(chart,"setXCutInterval",new Class<?>[]{float.class},HrvCardData.GAP_MINUTES);
        Class<?> unit=Class.forName("com.heytap.health.core.widget.charts.data.TimeUnit",false,loader);
        HostDatabase.call(chart,"setXAxisTimeUnit",new Class<?>[]{unit},unit.getField("MINUTE").get(null));
        float inset=2*context.getResources().getDisplayMetrics().density;
        HostDatabase.call(chart,"setViewPortOffsets",new Class<?>[]{float.class,float.class,float.class,float.class},inset,inset,inset,inset);
        Object animator=HostDatabase.call(chart,"getAnimator");
        HostDatabase.call(animator,"setPhaseX",new Class<?>[]{float.class},1f);
        HostDatabase.call(animator,"setPhaseY",new Class<?>[]{float.class},1f);
    }

    void render(HrvCardData.Day day) throws Exception {
        if(day==null||day.points().isEmpty()){close();return;}
        for(int i=0;i<frame.getChildCount();i++){
            View child=frame.getChildAt(i);if(child==content)continue;
            hidden.putIfAbsent(child,child.getVisibility());child.setVisibility(View.GONE);
        }
        if(content.getParent()==null)frame.addView(content);
        frame.setVisibility(View.VISIBLE);content.setVisibility(View.VISIBLE);
        if(day==rendered)return;
        List<Object> points=new ArrayList<>();int min=200,max=0;
        for(var p:day.points()){
            points.add(entryType.getConstructor(long.class,float.class).newInstance(p.time(),(float)p.value()));
            min=Math.min(min,p.value());max=Math.max(max,p.value());
        }
        var range=HrvCardData.previewRange(day);
        HostDatabase.call(chart,"setTimeXAxisMinimum",new Class<?>[]{long.class},range.start());
        HostDatabase.call(chart,"setTimeXAxisMaximum",new Class<?>[]{long.class},range.end());
        float padding=Math.max(5f,(max-min)*0.15f),low=Math.max(0,min-padding),high=max+padding;
        HostDatabase.call(chart,"setYAxisRightValues",new Class<?>[]{float[].class},new float[]{low,(low+high)/2,high});
        setEntries.invoke(chart,points,Collections.emptyList());
        // Preserve isolated samples as points instead of inventing a continuous trace.
        Object data=HostDatabase.call(HostDatabase.call(chart,"getLineData"),"getDataSetByIndex",new Class<?>[]{int.class},0);
        HostDatabase.call(data,"setDrawCircles",new Class<?>[]{boolean.class},day.points().size()==1);
        HostDatabase.call(data,"setCircleRadius",new Class<?>[]{float.class},1.5f);
        HostDatabase.call(data,"setCircleColor",new Class<?>[]{int.class},HostDatabase.call(chart,"getLineColor"));
        chart.invalidate();rendered=day;
    }
    @Override public void close(){
        if(content.getParent()==frame)frame.removeView(content);
        hidden.forEach((view,visibility)->{if(view.getParent()==frame)view.setVisibility(visibility);});
        hidden.clear();rendered=null;
    }
}
