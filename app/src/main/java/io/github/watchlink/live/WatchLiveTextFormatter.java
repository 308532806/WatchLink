package io.github.watchlink.live;

import java.util.regex.Pattern;

/** Extracts identifiers without rewriting the source's display text or guessing watch width. */
public final class WatchLiveTextFormatter {
    private static final String CODE_LABEL = "(?:驿站取件码|快递柜取件码|凭码取餐|凭码取件|取餐凭证|取餐码|取餐号|取单码|取货码|取件码|取票码|提取码|pickup (?:code|number))"
            + "\\s*(?:为|是)?\\s*[:：#]?\\s*";
    // Do not let a long code backtrack into a shorter, plausible-looking prefix.
    static final Pattern LABELED_CODE = Pattern.compile(CODE_LABEL
            + "(?=[A-Za-z0-9·-]{0,127}[0-9])([A-Za-z0-9][A-Za-z0-9·-]{0,127})(?![A-Za-z0-9·-])",
            Pattern.CASE_INSENSITIVE);

    private WatchLiveTextFormatter() {}

    static String labeledCode(String text) {
        var match = LABELED_CODE.matcher(text);
        return match.find() ? match.group(1) : "";
    }

    static String cleanPickupCode(String raw) {
        String code = labeledCode(raw);
        return code.isEmpty() ? raw.trim() : code;
    }

    public static String compactGameFlashback(String actionLabel, int remainingSec, String fallbackText) {
        String label = actionLabel == null ? "" : actionLabel.trim();
        if (remainingSec > 0) return (label.isEmpty() ? "复活" : label) + " " + remainingSec + "秒";
        if (remainingSec == 0) {
            if (label.isEmpty()) return "已复活";
            return label.startsWith("已") ? label : "已" + label;
        }
        return fallbackText == null || fallbackText.isBlank() ? label : fallbackText.trim();
    }
}
