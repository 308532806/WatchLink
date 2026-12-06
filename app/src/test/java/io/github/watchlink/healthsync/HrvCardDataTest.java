package io.github.watchlink.healthsync;

import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class HrvCardDataTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static long time(String value) { return LocalDateTime.parse(value).atZone(ZONE).toInstant().toEpochMilli(); }
    @Test public void newestLocalDayExcludesPreviousDayAndDeduplicates() {
        long a=time("2026-12-06T00:05:00"), b=time("2026-12-06T11:44:00");
        var day=HrvCardData.latestDay(List.of(new HrvCardData.Point(a-600000,150),new HrvCardData.Point(b,60),
                new HrvCardData.Point(a,40),new HrvCardData.Point(a,40)),ZONE,b);
        assertNotNull(day);assertEquals(50,day.average());assertEquals(60,day.lastValue());assertEquals(b,day.latest());
        assertEquals(2,day.points().size());assertEquals(time("2026-12-06T00:00:00"),day.start());
    }
    @Test public void emptyInvalidAndFutureSamplesDoNotCreateAChart() {
        long now=time("2026-12-06T11:44:00");
        assertNull(HrvCardData.latestDay(List.of(),ZONE,now));
        assertNull(HrvCardData.latestDay(List.of(new HrvCardData.Point(now,0),new HrvCardData.Point(now,201),
                new HrvCardData.Point(now+1,60)),ZONE,now));
        assertEquals(1,HrvCardData.latestDay(List.of(new HrvCardData.Point(now,60)),ZONE,now).points().size());
    }
    @Test public void previewStaysBoundedAndPreservesActualExtremaAndEndpoints() {
        long start=time("2026-12-04T00:00:00");List<HrvCardData.Point> points=new ArrayList<>();
        for(int i=0;i<10000;i++)points.add(new HrvCardData.Point(start+i*5000L,20+i%150));
        var day=HrvCardData.latestDay(points,ZONE,time("2026-12-06T12:00:00"));
        assertTrue(day.points().size()<=HrvCardData.MAX_PREVIEW_POINTS);assertTrue(points.containsAll(day.points()));
        assertEquals(points.get(0),day.points().get(0));assertEquals(points.get(points.size()-1),day.points().get(day.points().size()-1));
        assertEquals(20,day.points().stream().mapToInt(HrvCardData.Point::value).min().orElseThrow());
        assertEquals(169,day.points().stream().mapToInt(HrvCardData.Point::value).max().orElseThrow());
    }
    @Test public void localDayRespectsDstRatherThanFixed24Hours() {
        ZoneId zone=ZoneId.of("America/New_York");long now=ZonedDateTime.of(2026,11,1,22,0,0,0,zone).toInstant().toEpochMilli();
        var day=HrvCardData.latestDay(List.of(new HrvCardData.Point(now,50)),zone,now);
        assertEquals(25*3600000L,day.end()-day.start());
    }
    @Test public void previewUsesWholeDayAndPlaces13HoursAtThirteenTwentyFourths() {
        long a=time("2026-12-06T01:00:00"),b=time("2026-12-06T13:00:00");
        var day=HrvCardData.latestDay(List.of(new HrvCardData.Point(a,40),new HrvCardData.Point(b,60)),ZONE,b);
        var range=HrvCardData.previewRange(day);
        assertEquals(time("2026-12-06T00:00:00"),range.start());
        assertEquals(time("2026-12-07T00:00:00"),range.end());
        assertEquals(13d/24,(b-range.start())/(double)(range.end()-range.start()),0.000001);
        var single=HrvCardData.previewRange(HrvCardData.latestDay(List.of(new HrvCardData.Point(b,60)),ZONE,b));
        assertEquals(range,single);
    }
    @Test public void historicalPreviewKeepsItsOwnDate() {
        long sample=time("2026-12-04T13:00:00");
        var day=HrvCardData.latestDay(List.of(new HrvCardData.Point(sample,60)),ZONE,time("2026-12-06T13:00:00"));
        var range=HrvCardData.previewRange(day);
        assertEquals(time("2026-12-04T00:00:00"),range.start());
        assertEquals(time("2026-12-05T00:00:00"),range.end());
    }
    @Test public void denseClusterCannotDiscardSparseContinuousTail() {
        long start=time("2026-12-06T00:00:00");List<HrvCardData.Point> input=new ArrayList<>();
        for(int i=0;i<10000;i++)input.add(new HrvCardData.Point(start+i*100,50+i%50));
        for(int i=1;i<=23;i++)input.add(new HrvCardData.Point(start+i*3600000L,50));
        var day=HrvCardData.latestDay(input,ZONE,time("2026-12-06T23:59:00"));
        assertTrue(day.points().size()<=HrvCardData.MAX_PREVIEW_POINTS);
        for(int i=1;i<day.points().size();i++)
            assertTrue(day.points().get(i).time()-day.points().get(i-1).time()<=HrvCardData.GAP_MINUTES*60000);
    }
    @Test public void realLongGapBoundariesSurviveCompaction() {
        long start=time("2026-12-06T00:00:00");List<HrvCardData.Point> input=new ArrayList<>();
        for(int i=0;i<300;i++)input.add(new HrvCardData.Point(start+i*1000L,40+i%20));
        long next=start+5*3600000L;
        for(int i=0;i<300;i++)input.add(new HrvCardData.Point(next+i*1000L,50+i%20));
        var day=HrvCardData.latestDay(input,ZONE,time("2026-12-06T12:00:00"));
        assertTrue(day.points().contains(input.get(299)));assertTrue(day.points().contains(input.get(300)));
        assertTrue(input.get(300).time()-input.get(299).time()>HrvCardData.GAP_MINUTES*60000);
    }
}
