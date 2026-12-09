package io.github.watchlink.xposed;

/** Journal the user's original setting durably before borrowing it for a short screen-off request. */
final class ScreenTimeoutOverride {
    static final int TEMPORARY = 1_000;

    interface Settings {
        Integer pending();
        boolean save(int original);
        boolean clear();
        int read() throws Exception;
        boolean write(int timeout);
    }

    static boolean begin(Settings settings) throws Exception {
        // A previous interrupted attempt must be resolved before starting another.
        if (!restore(settings)) return false;
        int original = settings.read();
        if (original == TEMPORARY || !settings.save(original)) return false;
        if (settings.write(TEMPORARY)) return true;
        restore(settings);
        return false;
    }

    static boolean restore(Settings settings) throws Exception {
        Integer pending = settings.pending();
        if (pending == null) return true;
        int current = settings.read();
        if (current == TEMPORARY && (!settings.write(pending) || settings.read() == TEMPORARY)) return false;
        // A changed setting belongs to the user; also handles a crash after journaling but before applying.
        return settings.clear();
    }

    private ScreenTimeoutOverride() {}
}
