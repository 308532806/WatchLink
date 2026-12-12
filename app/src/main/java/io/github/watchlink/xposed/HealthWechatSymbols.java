package io.github.watchlink.xposed;

/**
 * PhoneService, classes2.dex (receiver/sender) and classes11.dex (policy/icons).
 * Several boolean getters and metadata setters have identical signatures. Select the
 * verified group using the DEX-resolved sender and check every signature in its host loader.
 */
record HealthWechatSymbols(String master, String appEnabled, String nativePush,
                           String collaborate, String collaborateGetter, String shouldRemind,
                           Switches switches, AppInfo info, Icons icons, Codec codec) {
    record Switches(String owner, String getter, String sync, String supported) {}
    record AppInfo(String owner, String util, String lookup, String setVersion, String setName, String setKind) {}
    record Icons(String owner, String cloud, String single, String getter, String modern,
                 String enqueue, String reply) {}
    record Codec(String encoder, String encode, String linkPolicy, String linkSupported) {}

    // 17.0.10.330
    private static final HealthWechatSymbols OCP = new HealthWechatSymbols(
            "c", "d", "e", "ocg", "b", "g",
            new Switches("ocb", "b", "d", "c"),
            new AppInfo("mum", "oby", "a", "a", "d", "b"),
            new Icons("occ", "g", "b", "a", "b", "c", "d"),
            new Codec("nei", "b", "ocr", "b"));

    // 17.0.11.300. oco.g() now reads device support, whereas i() checks lock/screen state.
    private static final HealthWechatSymbols OCZ = new HealthWechatSymbols(
            "e", "c", "d", "oco", "e", "i",
            new Switches("ocm", "a", "e", "b"),
            new AppInfo("mut", "ocl", "d", "d", "c", "e"),
            new Icons("ocj", "f", "c", "b", "a", "e", "e"),
            new Codec("nel", "d", "odb", "a"));

    static HealthWechatSymbols resolve(HealthSymbolResolver.Symbols sdk) {
        if (sdk == null || !"j".equals(sdk.notifyReminderMethod())) return null;
        if ("ocp".equals(sdk.notifySendDataClass())) return OCP;
        if ("ocz".equals(sdk.notifySendDataClass())) return OCZ;
        return null;
    }

    boolean matchesIcons(HealthSymbolResolver.Symbols sdk) {
        return icons.owner().equals(sdk.iconPushMgrClass())
                && icons.cloud().equals(sdk.iconCloudListMethod())
                && icons.single().equals(sdk.iconSendSingleMethod());
    }
}
