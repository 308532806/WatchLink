package io.github.watchlink.diagnostics;

/** Only confirmed failures of the same installed host/module may trip the UI circuit. */
public final class StartupWindow {
    public static final long WINDOW_MS = 6_000L;
    public static final int LIMIT = 2;

    public static int failures(int prior, boolean sameVersion, boolean pending,
                               long start, long end, long death, boolean crashed) {
        if (!sameVersion || !pending || !crashed || start <= 0 || end < start
                || death < start || death > end) return 0;
        return Math.min(LIMIT, Math.max(0, prior) + 1);
    }

    private StartupWindow() {}
}
