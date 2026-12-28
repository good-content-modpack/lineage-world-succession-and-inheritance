package com.goodcontent.lineage.feasibility;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FixtureRestorationTest {
    @Test void stagedCleanupPreservesPrimaryFailureAndAttemptsEveryOwnedStep() {
        var effects = new java.util.ArrayList<String>();
        var primary = new IllegalStateException("snapshot supplier failed");
        assertSame(primary, assertThrows(IllegalStateException.class, () -> {
            try (var cleanup = new FixtureRestoration.Scope()) {
                cleanup.defer("restore arena", () -> effects.add("restore"));
                cleanup.defer("report evidence", () -> { throw new IOException("evidence path unavailable"); });
                cleanup.defer("discard actor", () -> effects.add("actor"));
                throw primary;
            }
        }));
        assertEquals(java.util.List.of("actor", "restore"), effects);
        assertEquals("report evidence", primary.getSuppressed()[0].getCause().getSuppressed()[0].getMessage());
    }

    @Test void firstRemovalFailureDoesNotSkipLaterRestorationAndFlush(@TempDir Path temp) throws Exception {
        var restoration = new FixtureRestoration();
        var steps = new ArrayList<String>();
        restoration.attempt("first removal", () -> { throw new IOException("fault injection"); });
        restoration.attempt("second removal", () -> steps.add("removed"));
        restoration.attempt("restore block", () -> steps.add("restored"));
        restoration.attempt("flush", () -> steps.add("flushed"));
        assertEquals(List.of("removed", "restored", "flushed"), steps);
        assertFalse(restoration.clean());
        assertEquals("first removal", assertThrows(IOException.class, restoration::requireClean).getSuppressed()[0].getMessage());

        Path root = Files.createDirectory(temp.resolve("lineage-lifecycle-" + "a".repeat(32)));
        Path world = Files.createDirectory(root.resolve("world"));
        Files.writeString(root.resolve(".lineage-lifecycle-fixture"), "world-axiom-lifecycle-v1\n" + root.getFileName() + "\n");
        assertEquals(root, LifecycleFixtureGuard.requireDisposable(root, world, root.toString()));
        LifecycleFixtureGuard.quarantine(root, "restore failed");
        LifecycleFixtureGuard.quarantine(root, "must not replace");
        assertEquals("restore failed\n", Files.readString(root.resolve(".lineage-lifecycle-contaminated")));
        assertThrows(IOException.class, () -> LifecycleFixtureGuard.requireDisposable(root, world, root.toString()));
    }

    @Test void cleanupUsesEntityIdentityNotItsPositionOrValueEquality() {
        record Animal(String tag) {}
        var escaped = new Animal("same value");
        var visiting = new Animal("same value");
        var owned = new FixtureOwnedEntities<Animal>();
        owned.add(escaped); owned.add(escaped);
        assertEquals(1, owned.snapshot().size());
        assertSame(escaped, owned.snapshot().get(0));
        assertNotSame(visiting, owned.snapshot().get(0));
    }
}
