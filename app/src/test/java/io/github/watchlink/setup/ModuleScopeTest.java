package io.github.watchlink.setup;

import io.github.watchlink.alarm.probe.TargetProfile;
import io.github.libxposed.service.XposedService;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ModuleScopeTest {
    @Test public void unavailableRefreshKeepsPublishedSettingsForEveryToggle() throws Exception {
        var setting = ModuleScope.class.getDeclaredField("remoteSettings");
        var service = ModuleScope.class.getDeclaredField("framework");
        var refresh = ModuleScope.class.getDeclaredMethod("readFrameworkState");
        setting.setAccessible(true);
        service.setAccessible(true);
        refresh.setAccessible(true);
        Object originalSetting = setting.get(null);
        var snapshot = ModuleScope.class.getDeclaredField("snapshot");
        snapshot.setAccessible(true);
        Object originalSnapshot = snapshot.get(null);
        var publish = ModuleScope.class.getDeclaredMethod("publish");
        publish.setAccessible(true);
        Object originalService = service.get(null);
        try {
            service.set(null, null);
            // Simulate repeated UI polls during a temporary framework disconnection.
            for (boolean confirmed : new boolean[]{true, false}) {
                var settings = SettingsSnapshot.read(java.util.Map.of(
                        WatchLinkPrefs.KEY_NOTIFY_REMOVAL_SYNC_ENABLED, confirmed,
                        WatchLinkPrefs.KEY_TIMER_ENABLED, confirmed,
                        HealthPurificationConfig.RELEASE_MAIN, confirmed));
                setting.set(null, settings);
                publish.invoke(null);
                ModuleScope.View before = ModuleScope.inspect();
                for (int poll = 0; poll < 3; poll++) {
                    refresh.invoke(null);
                    publish.invoke(null);
                    assertSame(settings, before.settings());
                    assertSame(settings, ModuleScope.inspect().settings());
                    assertFalse(ModuleScope.inspect().remotePrefsSupported());
                }
            }
        } finally {
            setting.set(null, originalSetting);
            snapshot.set(null, originalSnapshot);
            service.set(null, originalService);
        }
    }

    private static ModuleScope.View state(boolean framework, boolean clockGrant, boolean healthGrant,
                                          boolean clockHook, boolean healthHook) {
        return state(framework, 102, clockGrant, healthGrant, false, clockHook, healthHook, false,
                new ModuleScope.TargetRuntime("UP_TO_DATE", 92),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 92),
                ModuleScope.TargetRuntime.ABSENT);
    }

    private static ModuleScope.View state(boolean framework, int api, boolean clockGrant, boolean healthGrant,
                                          boolean calendarGrant, boolean clockHook, boolean healthHook,
                                          boolean calendarHook,
                                          ModuleScope.TargetRuntime clockRt, ModuleScope.TargetRuntime healthRt,
                                          ModuleScope.TargetRuntime calendarRt) {
        return new ModuleScope.View(framework, "LSPosed", "2.2.1", api,
                clockGrant, healthGrant, calendarGrant,
                clockHook, healthHook, calendarHook,
                clockRt, healthRt, calendarRt,
                false, false, "IDLE", true, true, false);
    }

    @Test public void grantedScopesAloneDoNotConfirmThatReminderCodeIsRunning() {
        assertTrue(state(true, true, true, false, false).configured());
        assertFalse(state(true, true, true, true, false).active());
        assertFalse(state(true, true, true, false, true).active());
        assertTrue(state(true, true, true, true, true).active());
    }

    @Test public void aRevokedScopeTakesPrecedenceOverAnAlreadyLoadedHost() {
        assertFalse(state(true, true, false, true, true).active());
        assertFalse(state(true, false, true, true, true).active());
    }

    @Test public void twoHostRepliesCanConfirmActivityWhenFrameworkServiceIsUnavailable() {
        assertFalse(state(false, false, false, true, true).configured());
        assertTrue(state(false, false, false, true, true).active());
        assertFalse(state(false, false, false, false, true).active());
    }

    @Test public void optionalCalendarScopeDoesNotBlockCoreActivityAndTracksItsOwnReadiness() {
        var coreOnly = state(true, 102, true, true, false, true, true, false,
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                ModuleScope.TargetRuntime.ABSENT);
        assertTrue(coreOnly.configured());
        assertTrue(coreOnly.active());
        assertFalse(coreOnly.calendarReady());
        assertFalse(coreOnly.hasStaleTarget());

        var staleCal = state(true, 102, true, true, true, true, true, false,
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                new ModuleScope.TargetRuntime("STALE", 90));
        assertTrue(staleCal.hasStaleTarget());
        assertFalse(staleCal.calendarReady());

        var readyCal = state(true, 102, true, true, true, true, true, true,
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91));
        assertTrue(readyCal.calendarReady());
        assertFalse(readyCal.hasStaleTarget());
    }

    @Test public void api102TargetRuntimeDetectsStaleTargetsAndSummarizesHotReloadOutcomes() {
        var stale = state(true, 102, true, true, false, false, true, false,
                new ModuleScope.TargetRuntime("STALE", 90),
                new ModuleScope.TargetRuntime("UP_TO_DATE", 91),
                ModuleScope.TargetRuntime.ABSENT);
        assertTrue(stale.supportsApi102());
        assertTrue(stale.hasStaleTarget());
        assertTrue(stale.canHotReloadAny());

        var api101 = state(true, 101, true, true, false, true, true, false,
                ModuleScope.TargetRuntime.UNSUPPORTED, ModuleScope.TargetRuntime.UNSUPPORTED,
                ModuleScope.TargetRuntime.UNSUPPORTED);
        assertFalse(api101.supportsApi102());
        assertFalse(api101.hasStaleTarget());
        assertFalse(api101.canHotReloadAny());

        assertEquals(new ModuleScope.TargetRuntime("STALE", 90), ModuleScope.classifyState("STALE", 90));
        assertEquals(ModuleScope.TargetRuntime.ABSENT, ModuleScope.classifyState("UNKNOWN", 10));
        assertEquals("SUCCEEDED", ModuleScope.summarizeHotReload(Set.of("SUCCEEDED")));
        assertEquals("FAILED", ModuleScope.summarizeHotReload(Set.of("SUCCEEDED", "FAILED")));
        assertEquals("UNSUPPORTED", ModuleScope.summarizeHotReload(Set.of("UNSUPPORTED", "SUCCEEDED")));
    }

    // Drive the real service wrapper through its AIDL interface without Android Binder or a device.
    private static XposedService framework(IntSupplier api, Supplier<?> targets) throws Exception {
        Class<?> aidl = Class.forName("io.github.libxposed.service.IXposedService");
        Object binder = Proxy.newProxyInstance(aidl.getClassLoader(), new Class<?>[]{aidl},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getApiVersion" -> api.getAsInt();
                    case "getRunningTargets" -> targets.get();
                    default -> throw new AssertionError("Unexpected framework call: " + method.getName());
                });
        var ctor = XposedService.class.getDeclaredConstructor(aidl);
        ctor.setAccessible(true);
        return ctor.newInstance(binder);
    }

    private static void expectReloadStatus(String status, XposedService service) {
        var replies = new ArrayList<ModuleScope.HotReloadResult>();
        ModuleScope.startHotReload(null, service, false, replies::add);
        assertEquals(List.of(new ModuleScope.HotReloadResult(status, java.util.Map.of())), replies);
    }

    @Test public void reloadOnlyReportsNoTargetsAfterAConfirmedEmptyApi102Query() throws Exception {
        expectReloadStatus("DISCONNECTED", null);
        expectReloadStatus("UNSUPPORTED", framework(() -> 101, () -> { throw new AssertionError(); }));
        expectReloadStatus("QUERY_FAILED", framework(() -> { throw new IllegalStateException(); }, List::of));
        expectReloadStatus("QUERY_FAILED", framework(() -> 102, () -> { throw new IllegalStateException(); }));
        expectReloadStatus("QUERY_FAILED", framework(() -> 102, () -> null));
        expectReloadStatus("NO_TARGETS", framework(() -> 102, List::of));
    }

    @Test public void binderLossAfterEnumeratingTargetsAlsoCompletesTheRequest() throws Exception {
        Class<?> parcel = Class.forName("io.github.libxposed.service.HookedProcess");
        Object process = parcel.getDeclaredConstructor().newInstance();
        parcel.getField("processName").set(process, "com.huawei.health:PhoneService");
        parcel.getField("state").setInt(process, parcel.getField("TARGET_STATE_STALE").getInt(null));
        AtomicBoolean enumerated = new AtomicBoolean();
        var service = framework(() -> {
            if (enumerated.get()) throw new IllegalStateException("service disconnected");
            return 102;
        }, () -> {
            enumerated.set(true);
            return List.of(process);
        });
        expectReloadStatus("QUERY_FAILED", service);
        assertTrue(enumerated.get());
    }

    @Test public void partialReloadTimeoutKeepsMissingProcessInTheReport() {
        var batch = new ModuleScope.ReloadBatch(List.of("health", "cards"));
        assertFalse(batch.reply("health", "SUCCEEDED"));
        assertFalse(batch.reply("health", "SUCCEEDED"));
        var partial = batch.result();
        assertEquals("TIMED_OUT", partial.status());
        assertEquals("TIMED_OUT", partial.processes().get("cards"));
        assertTrue(batch.reply("cards", "SUCCEEDED"));
        assertEquals("SUCCEEDED", batch.result().status());
        assertEquals("TIMED_OUT", partial.processes().get("cards"));
    }

    @Test public void reloadRoutesIncludeOptionalAndAuxiliaryProcesses() {
        for (String process : List.of("com.heytap.health", "com.heytap.health:SportDaemonService",
                "com.heytap.mydevices:cards", "com.huawei.health:worker", "com.huawei.health:DaemonService", "com.android.incallui")) {
            assertTrue(process, TargetProfile.hostsModule(process));
        }
        assertFalse(TargetProfile.hostsModule("com.heytap.health:unrelated"));
        assertFalse(TargetProfile.hostsModule("com.heytap.mydevices:unrelated"));
        assertFalse(TargetProfile.hostsModule("com.android.systemui"));
    }

    @Test public void scopeListContainsClockCalendarHealthWirelessUmsAndMyDevicesWithoutSystemUi() throws Exception {
        List<String> declared = Files.readAllLines(Path.of("src/main/resources/META-INF/xposed/scope.list"));
        String clock = TargetProfile.CLOCK.packageName;
        String calendar = TargetProfile.CALENDAR.packageName;
        String health = TargetProfile.HEALTH.packageName;
        String wireless = TargetProfile.WIRELESS_SETTINGS.packageName;
        String ums = TargetProfile.UMS.packageName;
        String myDevices = TargetProfile.MY_DEVICES.packageName;
        String ohealth = "com.heytap.health";
        String incall = "com.android.incallui";
        assertEquals(Set.of(clock, calendar, health, wireless, ums, myDevices, ohealth, incall, "system"), Set.copyOf(declared));
        assertFalse(declared.contains("com.android.systemui"));
        assertEquals(List.of(clock, health), ModuleScope.missingFrom(List.of()));
        assertEquals(List.of(clock), ModuleScope.missingFrom(List.of(health)));
        assertEquals(List.of(health), ModuleScope.missingFrom(List.of(clock)));
        assertTrue(ModuleScope.missingFrom(List.of(clock, health)).isEmpty());
        assertEquals(List.of(calendar, wireless, ums, myDevices, ohealth, incall),
                ModuleScope.missingPackages(ModuleScope.OPTIONAL_PACKAGES, List.of(clock, health)));
        assertTrue(ModuleScope.missingPackages(ModuleScope.OPTIONAL_PACKAGES,
                List.of(clock, health, calendar, wireless, ums, myDevices, ohealth, incall)).isEmpty());
    }
}
