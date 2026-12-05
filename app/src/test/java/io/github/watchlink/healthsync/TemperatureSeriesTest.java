package io.github.watchlink.healthsync;
import java.time.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class TemperatureSeriesTest {
    private TemperatureSeries.Sample at(String t,int value){return new TemperatureSeries.Sample(Instant.parse(t).toEpochMilli(),value);}
    @Test public void naturalDaysCrossMonthYearAndTimeZone(){
        var rows=List.of(at("2026-12-31T15:59:00Z",3601),at("2026-12-31T16:01:00Z",3651),at("2027-01-01T12:00:00Z",3701));
        var days=TemperatureSeries.days(rows,ZoneId.of("Asia/Shanghai"));assertEquals(2,days.size());assertEquals(LocalDate.of(2026,12,31),days.get(0).date());assertEquals(2,days.get(1).stats().count());assertEquals(3676,days.get(1).stats().mean(),0);
    }
    @Test public void periodFiltersDoNotInventMissingDaysAndRemainChronological(){
        var a=at("2026-12-01T01:00:00Z",3500);var b=at("2026-12-03T01:00:00Z",3700);var c=at("2027-01-01T01:00:00Z",3800);
        var period=TemperatureSeries.between(List.of(c,b,a),a.time(),b.time());assertEquals(List.of(a,b),period);assertEquals(2,TemperatureSeries.days(period,ZoneOffset.UTC).size());
        var stats=TemperatureSeries.stats(period);assertEquals(3600,stats.mean(),0);assertEquals(3500,stats.min());assertEquals(3700,stats.max());assertEquals(b,stats.latest());
    }
    @Test public void emptyAndSingleSampleHaveExplicitSemantics(){
        var empty=TemperatureSeries.stats(List.of());assertEquals(0,empty.count());assertTrue(Double.isNaN(empty.mean()));assertNull(empty.latest());assertTrue(TemperatureSeries.days(List.of(),ZoneOffset.UTC).isEmpty());
        var one=at("2026-12-01T00:00:00Z",3652);var stats=TemperatureSeries.stats(List.of(one));assertEquals(3652,stats.min());assertEquals(stats.min(),stats.max());assertEquals(3652,stats.mean(),0);
    }
    @Test public void daylightSavingUsesCalendarDayNotFixed24Hours(){
        var days=TemperatureSeries.days(List.of(at("2026-03-08T06:30:00Z",3600),at("2026-03-09T03:30:00Z",3700)),ZoneId.of("America/New_York"));assertEquals(1,days.size());assertEquals(2,days.get(0).stats().count());assertEquals(Instant.parse("2026-03-08T16:30:00Z").toEpochMilli(),days.get(0).time());
    }
    @Test public void axisScaleProducesCleanRoundHalfDegreeTicks(){
        var skin=TemperatureSeries.axisScale(33.7f,33.7f);assertEquals(33.0f,skin.low(),0.001f);assertEquals(34.0f,skin.high(),0.001f);assertEquals(3,skin.labelCount());
        var body=TemperatureSeries.axisScale(36.5f,37.3f);assertEquals(36.0f,body.low(),0.001f);assertEquals(37.5f,body.high(),0.001f);assertEquals(4,body.labelCount());
        var wide=TemperatureSeries.axisScale(32.1f,36.8f);assertTrue(wide.labelCount()>=3&&wide.labelCount()<=5);assertEquals(0f,((wide.high()-wide.low())/(wide.labelCount()-1))%0.5f,0.001f);
    }
}
