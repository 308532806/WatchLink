package io.github.watchlink.xposed;

import static io.github.watchlink.notify.DisconnectNotificationQueue.Submission.*;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class NotificationDispatchAttemptTest {
    @Test public void voidReceiverReturnAloneDoesNotConfirmNativeSubmission() {
        var attempt = new HealthDisconnectNotificationBridge.DispatchAttempt(true);
        assertEquals(FAILED, attempt.result(false));
        assertEquals(UNKNOWN, attempt.result(true));
        attempt.rejected = true;
        assertEquals(FAILED, attempt.result(true));
        // A staged recovery or any accepted native send prevents a duplicate alert.
        attempt.accepted = true;
        assertEquals(ACCEPTED, attempt.result(true));
    }
}
