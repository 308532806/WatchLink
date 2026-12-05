package io.github.watchlink.healthsync;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class SessionWorkTest {
    @Test public void rejectedSubmissionReleasesPendingAndReportsFailure(){
        AtomicBoolean pending=new AtomicBoolean(true);AtomicReference<Throwable> error=new AtomicReference<>();
        SessionWork.submit(r->{throw new RejectedExecutionException();},pending,()->fail("must not run"),e->{assertFalse(pending.get());error.set(e);});
        assertTrue(error.get() instanceof RejectedExecutionException);
    }
    @Test public void linkageErrorReleasesWorkingBeforeCallback(){
        AtomicBoolean working=new AtomicBoolean(true);AtomicInteger failures=new AtomicInteger();
        SessionWork.submit(Runnable::run,working,()->{throw new LinkageError();},e->{assertFalse(working.get());failures.incrementAndGet();});assertEquals(1,failures.get());
    }
    @Test public void successfulSessionRetainsClaimUntilItsLeaseCloses(){
        AtomicBoolean working=new AtomicBoolean(true);SessionWork.submit(Runnable::run,working,()->{},e->fail());assertTrue(working.get());
    }
}
