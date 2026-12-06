package io.github.watchlink.healthsync;

/** Huawei ECG H5 parseEcgType labels. This translates stored results; it never analyses samples. */
public final class EcgSourceResult {
    public static String label(long code) {
        if (code == 1) return "窦性心律";
        if (code == 2) return "房性早搏";
        if (code == 4) return "室性早搏";
        if (code == 8) return "房颤";
        if (code == 16 || code == 32 || code == 64 || code == 128) return "不确定";
        return "未提供分析结果";
    }
    private EcgSourceResult() {}
}
