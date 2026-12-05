package io.github.watchlink.healthsync;
/** Exported Health URI. No device ID or private Bluetooth commands are supplied. */
public final class HuaweiDeviceRoute {
 public static final String URI="huaweischeme://healthapp/devicemanagement";
 public interface Launcher { boolean deepLink(String uri); void home(); }
 public static void open(Launcher launcher){boolean opened=false;try{opened=launcher.deepLink(URI);}catch(RuntimeException ignored){}if(!opened)launcher.home();}
 private HuaweiDeviceRoute(){}
}
