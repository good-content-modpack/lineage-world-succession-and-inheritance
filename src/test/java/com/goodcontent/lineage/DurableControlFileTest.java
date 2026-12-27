package com.goodcontent.lineage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DurableControlFileTest {
    @TempDir Path directory;
    private static final byte[] PROPOSED = "new authority".getBytes(StandardCharsets.UTF_8);

    private static DurableControlFile.DirectoryBarrier barrier(Force step) {
        return new DurableControlFile.DirectoryBarrier() {
            public void force() throws IOException { step.force(); }
            public void close() {}
        };
    }
    @FunctionalInterface private interface Force { void force() throws IOException; }

    @Test void unavailableDirectoryBarrierNeverInstallsNewAuthority() throws Exception {
        Path path = Files.writeString(directory.resolve("control"), "old authority");
        var error = assertThrows(IOException.class, () -> DurableControlFile.replace(path, PROPOSED,
                ignored -> barrier(() -> { throw new IOException("unsupported directory force"); })));
        assertFalse(error instanceof DurableControlFile.DurabilityUnconfirmed);
        assertEquals("old authority", Files.readString(path));
        try (var entries = Files.list(directory)) { assertEquals(1, entries.count()); }
    }

    @Test void postInstallBarrierMayBeRetriedOnlyWithExactBytes() throws Exception {
        Path path = Files.writeString(directory.resolve("control"), "old authority");
        var calls = new AtomicInteger();
        DurableControlFile.replace(path, PROPOSED, p -> barrier(() -> {
            if (calls.incrementAndGet() == 2) throw new IOException("transient directory I/O failure after rename");
        }));
        assertEquals(3, calls.get());
        assertArrayEquals(PROPOSED, Files.readAllBytes(path));

        calls.set(0);
        assertThrows(DurableControlFile.DurabilityUnconfirmed.class,
                () -> DurableControlFile.replace(path, PROPOSED, p -> barrier(() -> {
                    if (calls.incrementAndGet() == 2) {
                        Files.writeString(path, "another owner's changed bytes");
                        throw new IOException("post-install barrier failed");
                    }
                })));
        assertEquals(2, calls.get(), "different bytes must not cross the retry barrier");
        assertEquals("another owner's changed bytes", Files.readString(path));
    }

    @Test void persistentPostInstallFailureRemainsUnconfirmedDespiteVisibleBytes() throws Exception {
        Path path = directory.resolve("control");
        var calls = new AtomicInteger();
        assertThrows(DurableControlFile.DurabilityUnconfirmed.class,
                () -> DurableControlFile.replace(path, PROPOSED, p -> barrier(() -> {
                    if (calls.incrementAndGet() > 1) throw new IOException("persistent directory outage");
                })));
        assertArrayEquals(PROPOSED, Files.readAllBytes(path));
        assertEquals(3, calls.get());
        DurableControlFile.confirm(path, PROPOSED); // Later explicit observation of the exact installed bytes can finish recovery.
    }
}
