package com.goodcontent.lineage.feasibility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** Disk-only guard checks. Never starts Forge, a GameTest campaign or a world. */
public final class LifecycleFixtureGuardContract {
    public static void main(String[] args) throws IOException {
        Path temporary = Files.createTempDirectory("lineage-lifecycle-guard-").toRealPath();
        try {
            Path ordinary = Files.createDirectory(temporary.resolve("run"));
            Path ordinaryWorld = Files.createDirectory(ordinary.resolve("world"));
            Path originalData = Files.createDirectories(ordinary.resolve(".lineage/control")).resolve("lineage-data");
            Files.writeString(originalData, "untouched");
            expectFailure(() -> LifecycleFixtureGuard.requireDisposable(ordinary, ordinaryWorld, ordinary.toString()));

            Path owned = Files.createDirectory(temporary.resolve("lineage-lifecycle-0123456789abcdef0123456789abcdef"));
            Path ownedWorld = Files.createDirectory(owned.resolve("world"));
            expectFailure(() -> LifecycleFixtureGuard.requireDisposable(owned, ownedWorld, owned.toString()));
            Files.writeString(owned.resolve(".lineage-lifecycle-fixture"), "world-axiom-lifecycle-v1\n" + owned.getFileName() + "\n");
            if (!owned.equals(LifecycleFixtureGuard.requireDisposable(owned, ownedWorld, owned.toString()))) {
                throw new AssertionError("Expected explicitly owned fixture");
            }
            expectFailure(() -> LifecycleFixtureGuard.requireDisposable(owned, ordinaryWorld, owned.toString()));
            Files.delete(ownedWorld);
            Files.createSymbolicLink(ownedWorld, ordinaryWorld);
            expectFailure(() -> LifecycleFixtureGuard.requireDisposable(owned, ownedWorld, owned.toString()));
            Files.delete(ownedWorld);
            Files.createDirectory(ownedWorld);
            Files.createSymbolicLink(owned.resolve(".lineage"), ordinary.resolve(".lineage"));
            expectFailure(() -> LifecycleFixtureGuard.requireDisposable(owned, ownedWorld, owned.toString()));
            if (!Files.readString(originalData).equals("untouched")) throw new AssertionError("Foreign lineage was touched");
            System.out.println("LifecycleFixtureGuardContract PASS");
        } finally {
            try (var paths = Files.walk(temporary)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void expectFailure(IoOperation operation) throws IOException {
        try { operation.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Non-disposable fixture path accepted");
    }

    @FunctionalInterface private interface IoOperation { void run() throws IOException; }
}
