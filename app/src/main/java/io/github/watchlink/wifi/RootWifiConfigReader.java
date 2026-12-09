package io.github.watchlink.wifi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

/**
 * On-demand Root reader for Route 1A bulk initial Wi-Fi sync.
 * Only invoked explicitly by the user inside WatchLink UI on a background IO thread.
 * Reads WifiConfigStore.xml directly into memory, never writes temp files, and never logs contents.
 */
public final class RootWifiConfigReader {
    public static final String WIFI_CONFIG_STORE_PATH =
            "/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml";
    private static final long TIMEOUT_SECONDS = 15L;
    private static final int MAX_XML_BYTES = 4 * 1024 * 1024; // 4 MiB safety cap

    public enum Status {
        OK,
        EMPTY,
        ROOT_DENIED,
        FILE_UNAVAILABLE,
        PARSE_ERROR,
        TIMEOUT,
    }

    public record Result(Status status, List<WifiNetworkRecord> networks) {
        public static Result error(Status status) {
            return new Result(status, Collections.emptyList());
        }
    }

    private RootWifiConfigReader() {}

    public static Result readSavedNetworks() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        try {
            Process process = new ProcessBuilder("su", "-c", "cat " + WIFI_CONFIG_STORE_PATH).start();
            return readProcess(process, deadline);
        } catch (IOException denied) {
            return Result.error(Status.ROOT_DENIED);
        }
    }

    static Result readProcess(Process process, long deadline) {
        FutureTask<Result> output = new FutureTask<>(() -> parseOutput(process.getInputStream()));
        FutureTask<Boolean> missingFile = new FutureTask<>(() -> {
            try (InputStream input = process.getErrorStream(); WipingBuffer error = new WipingBuffer(1024)) {
                error.capture(input, 4096);
                String message = error.toString(StandardCharsets.UTF_8.name());
                return message.contains("No such file") || message.contains("not found");
            }
        });
        try {
            startReader(output, "WatchLink-wifi-output");
            startReader(missingFile, "WatchLink-wifi-error");
            if (!process.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                return Result.error(Status.TIMEOUT);
            }
            if (process.exitValue() != 0) {
                boolean missing = missingFile.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                return Result.error(missing ? Status.FILE_UNAVAILABLE : Status.ROOT_DENIED);
            }
            return output.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Result.error(Status.TIMEOUT);
        } catch (TimeoutException timedOut) {
            return Result.error(Status.TIMEOUT);
        } catch (ExecutionException failed) {
            return Result.error(Status.PARSE_ERROR);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
            output.cancel(true);
            missingFile.cancel(true);
        }
    }

    private static void startReader(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static Result parseOutput(InputStream stream) throws IOException {
        try (InputStream input = stream; WipingBuffer data = new WipingBuffer(65_536)) {
            if (!data.capture(input, MAX_XML_BYTES)) return Result.error(Status.PARSE_ERROR);
            if (data.size() == 0) return Result.error(Status.FILE_UNAVAILABLE);
            try (InputStream xml = data.inputStream()) {
                List<WifiNetworkRecord> records = WifiConfigStoreParser.parse(xml);
                return records.isEmpty() ? Result.error(Status.EMPTY)
                        : new Result(Status.OK, Collections.unmodifiableList(records));
            }
        }
    }

    private static final class WipingBuffer extends ByteArrayOutputStream {
        WipingBuffer(int initialSize) { super(initialSize); }

        boolean capture(InputStream input, int limit) throws IOException {
            byte[] chunk = new byte[8192];
            boolean complete = true;
            try {
                int count;
                while ((count = input.read(chunk)) != -1) {
                    int kept = Math.min(count, limit - size());
                    if (kept < count) complete = false;
                    write(chunk, 0, kept);
                }
                return complete;
            } finally {
                java.util.Arrays.fill(chunk, (byte) 0);
            }
        }

        InputStream inputStream() { return new ByteArrayInputStream(buf, 0, count); }

        @Override public void close() {
            java.util.Arrays.fill(buf, (byte) 0);
            reset();
        }
    }
}
