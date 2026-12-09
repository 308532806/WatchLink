package io.github.watchlink.wifi;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class RootWifiConfigReaderTest {
    private static final class PendingAuthorization extends Process {
        final CountDownLatch waiting = new CountDownLatch(1);
        final CountDownLatch stopped = new CountDownLatch(1);

        @Override public InputStream getInputStream() {
            return new InputStream() {
                @Override public int read() {
                    try { stopped.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return -1;
                }
            };
        }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public OutputStream getOutputStream() { throw new UnsupportedOperationException(); }
        @Override public int waitFor() throws InterruptedException { stopped.await(); return 1; }
        @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            waiting.countDown();
            return stopped.await(timeout, unit);
        }
        @Override public int exitValue() {
            if (isAlive()) throw new IllegalThreadStateException();
            return 1;
        }
        @Override public boolean isAlive() { return stopped.getCount() != 0; }
        @Override public void destroy() { stopped.countDown(); }
    }

    @Test(timeout = 5000) public void timeoutStopsProcessEvenWhileStdoutRemainsOpen() {
        PendingAuthorization prompt = new PendingAuthorization();
        var result = RootWifiConfigReader.readProcess(prompt, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(50));
        assertEquals(RootWifiConfigReader.Status.TIMEOUT, result.status());
        assertFalse(prompt.isAlive());
        assertTrue(result.networks().isEmpty());
    }

    @Test(timeout = 5000) public void cancellingReaderImmediatelyDismissesPendingProcess() throws Exception {
        PendingAuthorization prompt = new PendingAuthorization();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            RootWifiConfigReader.readProcess(prompt, System.nanoTime() + TimeUnit.MINUTES.toNanos(1));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        caller.start();
        try {
            assertTrue(prompt.waiting.await(2, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(2000);
            assertFalse(caller.isAlive());
            assertFalse(prompt.isAlive());
            assertTrue(interrupted.get());
        } finally {
            prompt.destroy();
            caller.interrupt();
        }
    }
}
