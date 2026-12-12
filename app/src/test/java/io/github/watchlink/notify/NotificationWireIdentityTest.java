package io.github.watchlink.notify;

import org.junit.Test;
import static org.junit.Assert.*;

public class NotificationWireIdentityTest {
    @Test public void aWellFormedDeleteWithTheWrongIdIsNotSafeToSend() {
        var post = NotificationWireIdentity.posted(new byte[]{25,1,65,26,4,0,0,0,1});
        byte[] deletion = {1,1,127,2,1,88,3,1,65,4,4,0,0,0,2};
        assertTrue(NotificationDeleteFrame.hasIdentity(deletion, 127));
        assertFalse(post.matches(NotificationWireIdentity.deleted(deletion)));
        deletion[14] = 1;
        assertTrue(post.matches(NotificationWireIdentity.deleted(deletion)));
        deletion[8] = 66;
        assertFalse(post.matches(NotificationWireIdentity.deleted(deletion)));
        assertFalse(post.matches(null));
    }

    @Test public void comparesWireFieldsWithDifferentPostAndDeleteTags() {
        var post = NotificationWireIdentity.posted(new byte[]{25,1,65,26,4,0,0,0,1,27,1,67,18,1,68});
        byte[] deletion = {3,1,65,4,4,0,0,0,1,5,1,67,6,1,68};
        assertEquals("IDENTITY_MATCH", post.comparison(NotificationWireIdentity.deleted(deletion)));
        deletion[8] = 2;
        assertEquals("IDENTITY_MISMATCH", post.comparison(NotificationWireIdentity.deleted(deletion)));
        deletion[8] = 1; deletion[14] = 69;
        assertEquals("OPTIONAL_MISMATCH", post.comparison(NotificationWireIdentity.deleted(deletion)));
        assertEquals("MISSING_ID", post.comparison(NotificationWireIdentity.deleted(new byte[]{3,1,65})));
        assertEquals("NotificationWireIdentity", post.toString());
    }
    @Test public void rejectsTruncatedAndDuplicateIdentityFields() {
        assertNull(NotificationWireIdentity.posted(new byte[]{25,2,65}));
        assertNull(NotificationWireIdentity.deleted(new byte[]{3,1,65,3,1,66}));
        assertNull(NotificationWireIdentity.deleted(new byte[]{3,(byte)128}));
    }
}
