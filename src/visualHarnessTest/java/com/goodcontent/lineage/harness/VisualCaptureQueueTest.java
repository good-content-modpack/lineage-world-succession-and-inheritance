package com.goodcontent.lineage.harness;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class VisualCaptureQueueTest {
    @Test void backToBackNamesWaitForEachOwnFrameAndCannotOverwrite() {
        var queue = new VisualCaptureQueue();
        assertTrue(queue.offer("first"));
        assertTrue(queue.offer("second.png"));
        assertFalse(queue.offer("first.png"));
        for (int i = 0; i < 19; i++) assertNull(queue.tick(true));
        assertEquals("first.png", queue.tick(true));
        for (int i = 0; i < 21; i++) assertNull(queue.tick(true));
        queue.done("second.png"); // stale completion does not release the real writer
        assertNull(queue.tick(true));
        queue.done("first.png");
        for (int i = 0; i < 19; i++) assertNull(queue.tick(true));
        assertEquals("second.png", queue.tick(true));
    }

    @Test void nameBoundAndClearingOldRequestsAreExplicit() {
        var queue = new VisualCaptureQueue();
        assertTrue(VisualCaptureQueue.validName("n".repeat(64)));
        assertFalse(VisualCaptureQueue.validName("n".repeat(65)));
        assertFalse(queue.offer("../escape"));
        for (int i = 0; i < 4; i++) assertTrue(queue.offer("name-" + i));
        assertFalse(queue.offer("excess"));
        queue.clearPending();
        assertNull(queue.tick(true));
        assertTrue(queue.offer("after"));
    }
}
