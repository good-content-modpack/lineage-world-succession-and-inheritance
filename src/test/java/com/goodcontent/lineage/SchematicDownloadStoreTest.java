package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class SchematicDownloadStoreTest {
    @TempDir Path game;

    @Test void savesIdempotentlyAndPreservesAConflictingLocalFile() throws Exception {
        byte[] first = "lineage-plan".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String hash = SchematicDownloadStore.hash(first);
        var saved = SchematicDownloadStore.save(game, "Builder", "workshop.nbt", hash, first);
        assertEquals(SchematicDownloadStore.Status.SAVED, saved.status());
        assertEquals(game.resolve("schematics/workshop.nbt"), saved.path());
        assertEquals(SchematicDownloadStore.Status.PRESENT,
                SchematicDownloadStore.save(game, "Builder", "workshop.nbt", hash, first).status());
        Files.writeString(saved.path(), "local-edit");
        var alternate = SchematicDownloadStore.save(game, "Builder", "workshop.nbt", hash, first);
        assertEquals(SchematicDownloadStore.Status.SAVED, alternate.status());
        assertTrue(alternate.path().getFileName().toString().contains("Builder"));
        assertTrue(alternate.path().getFileName().toString().contains(hash.substring(0, 8)));
        assertEquals("local-edit", Files.readString(saved.path()));
        assertTrue(SchematicDownloadStore.contains(game, "Builder", "workshop.nbt", hash));
    }

    @Test void interruptedOrShortWriteNeverPublishesPartialSchematic() throws Exception {
        byte[] content = {1, 2, 3};
        String digest = SchematicDownloadStore.hash(content);
        var shortWriter = (SchematicDownloadStore.StageWriter) (stage, bytes) -> Files.write(stage, new byte[]{bytes[0]});
        assertThrows(java.io.IOException.class,
                () -> SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content, shortWriter));
        assertThrows(java.io.IOException.class, () -> SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content,
                (stage, bytes) -> { shortWriter.write(stage, bytes); throw new java.io.IOException("simulated disk full"); }));
        try (var entries = Files.list(game.resolve("schematics"))) { assertEquals(0, entries.count()); }
        assertArrayEquals(content, Files.readAllBytes(SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content).path()));
    }

    @Test void concurrentCreationAtPublicationNeverClobbersTheLocalName() throws Exception {
        byte[] content = {1, 2, 3};
        Path target = game.resolve("schematics/plan.nbt");
        var result = SchematicDownloadStore.save(game, "Builder", "plan.nbt", SchematicDownloadStore.hash(content), content,
                (stage, bytes) -> {
                    Files.write(stage, bytes);
                    if (Files.notExists(target)) Files.writeString(target, "concurrent local edit");
                });
        assertNotEquals(target, result.path());
        assertEquals("concurrent local edit", Files.readString(target));
        assertArrayEquals(content, Files.readAllBytes(result.path()));
        try (var entries = Files.list(target.getParent())) { assertEquals(2, entries.count()); }
    }

    @Test void aFreedPrimaryDoesNotDuplicateAnAlreadyDownloadedAlternate() throws Exception {
        byte[] content = {1, 2, 3};
        String digest = SchematicDownloadStore.hash(content);
        Path primary = Files.writeString(Files.createDirectory(game.resolve("schematics")).resolve("plan.nbt"), "local file");
        var alternate = SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content);
        Files.delete(primary);
        var replay = SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content);
        assertEquals(new SchematicDownloadStore.Result(SchematicDownloadStore.Status.PRESENT, alternate.path()), replay);
        assertTrue(Files.notExists(primary));
    }

    @Test void nonregularCandidatesAreOccupiedButDoNotHideLaterNames() throws Exception {
        byte[] content = {1, 2, 3};
        String digest = SchematicDownloadStore.hash(content);
        Path root = Files.createDirectory(game.resolve("schematics"));
        Path directory = Files.createDirectory(root.resolve("plan.nbt"));
        Path alternate = Files.createDirectory(root.resolve("plan-Builder-" + digest.substring(0, 8) + ".nbt"));
        assertFalse(SchematicDownloadStore.contains(game, "Builder", "plan.nbt", digest));
        var result = SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content);
        assertEquals(root.resolve("plan-Builder-" + digest.substring(0, 12) + ".nbt"), result.path());
        assertTrue(Files.isDirectory(directory) && Files.isDirectory(alternate));
        assertTrue(SchematicDownloadStore.contains(game, "Builder", "plan.nbt", digest));
    }

    @Test void invalidDigestAndOversizedLocalFileCannotDriveAnUnboundedLookup() throws Exception {
        byte[] content = {1, 2, 3};
        String digest = SchematicDownloadStore.hash(content);
        Path local = Files.createDirectory(game.resolve("schematics")).resolve("plan.nbt");
        try (var oversized = new java.io.RandomAccessFile(local.toFile(), "rw")) {
            oversized.setLength(500L * 1024 * 1024);
        }
        assertFalse(SchematicDownloadStore.contains(game, "Builder", "plan.nbt", "x".repeat(64)));
        assertFalse(SchematicDownloadStore.contains(game, "Builder", "plan.nbt", digest));
        var result = SchematicDownloadStore.save(game, "Builder", "plan.nbt", digest, content);
        assertNotEquals(local, result.path());
        assertEquals(500L * 1024 * 1024, Files.size(local));
        assertTrue(SchematicDownloadStore.contains(game, "Builder", "plan.nbt", digest));
    }

    @Test void rejectsCorruptPayloadAndSanitizesNames() throws Exception {
        assertThrows(Exception.class, () -> SchematicDownloadStore.save(game, "../bad", "../bad.nbt",
                SchematicDownloadStore.hash("good".getBytes()), "bad".getBytes()));
    }
}
