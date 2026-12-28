package com.goodcontent.lineage.harness;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CannonVisualAdmissionTest {
    @Test void onlyMarkedFixtureRootCanCreateAVisualCannon(@TempDir Path root) throws Exception {
        Path world = Files.createDirectory(root.resolve("world"));
        assertFalse(CannonVisualAdmission.owns(root, world, root.toString()));
        Files.writeString(root.resolve(".lineage-cannon-visual-disposable"), "lineage-cannon-visual-v1\n" + root + "\n");
        assertTrue(CannonVisualAdmission.owns(root, world, root.toString()));
        Path other = Files.createDirectory(root.resolve("other"));
        assertFalse(CannonVisualAdmission.owns(root, other, root.toString()));
    }

    @Test void occupiedOrFailedPlacementDoesNotExposePreexistingBlockEntity() {
        var calls = new AtomicInteger();
        Object existing = new Object();
        assertNull(CannonVisualAdmission.place(true, () -> false, () -> calls.incrementAndGet() > 0, () -> existing));
        assertEquals(0, calls.get());
        assertNull(CannonVisualAdmission.place(true, () -> true, () -> false, () -> { fail("block entity read after failed placement"); return existing; }));
        Object created = new Object();
        assertSame(created, CannonVisualAdmission.place(true, () -> true, () -> true, () -> created));
    }
}
