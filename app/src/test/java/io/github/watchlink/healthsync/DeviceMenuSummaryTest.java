package io.github.watchlink.healthsync;
import org.junit.Test;
import static org.junit.Assert.*;
import io.github.watchlink.setup.SettingsPageRoute;
public class DeviceMenuSummaryTest {
 @Test public void externalRoutesOpenSettingsOnly(){for(String s:new String[]{"REMINDERS","LIVE","NOTIFICATIONS","SLEEP","HEALTH_SYNC","MY_DEVICES","BATTERY"})assertEquals(s,SettingsPageRoute.accept(s));for(String s:new String[]{null,"","HOME","WIFI_SYNC","DIAGNOSTICS","ROOT","HEALTH_SYNC ","health_sync"})assertNull(SettingsPageRoute.accept(s));}
 @Test public void summariesFailClosedAndCountEffectiveOptions(){assertEquals("未开启",DeviceMenuSummary.summary("MenuSleepItem",null));assertEquals("未开启",DeviceMenuSummary.summary("MenuSportHealthView",k->!k.equals(HealthSyncConfig.ENABLED)));assertEquals("已开启 4 项",DeviceMenuSummary.summary("MenuSleepItem",k->true));assertEquals("已开启 1 项",DeviceMenuSummary.summary("MenuClockView",k->k.equals("countdown_enabled")));assertEquals("未开启",DeviceMenuSummary.summary("MenuSleepItem",k->{throw new IllegalStateException();}));}
 @Test public void huaweiRouteFallsBackOnlyWhenNeeded(){for(int mode=0;mode<3;mode++){final int test=mode;int[] homes={0};HuaweiDeviceRoute.open(new HuaweiDeviceRoute.Launcher(){public boolean deepLink(String uri){assertEquals("huaweischeme://healthapp/devicemanagement",uri);if(test==2)throw new SecurityException();return test==0;}public void home(){homes[0]++;}});assertEquals(mode==0?0:1,homes[0]);}}
}
