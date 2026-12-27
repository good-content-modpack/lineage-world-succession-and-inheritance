package com.goodcontent.lineage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class LineagePlayerDataStoreTest {
    @TempDir Path root;
    private final ResourceLocation threads = new ResourceLocation("threads", "threads");
    private final UUID player = UUID.fromString("12345678-1234-5678-9abc-def012345678");

    @Test void missingStateHasEmptyDefaultAndRoundTrips() throws Exception {
        assertTrue(LineagePlayerDataStore.read(root, "lineage-a", threads, player).isEmpty());
        var payload = new CompoundTag(); payload.putString("card", "world_remembers");
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, payload);
        assertEquals("world_remembers", LineagePlayerDataStore.read(root, "lineage-a", threads, player).getString("card"));
    }

    @Test void playersAndNamespacesAreIsolated() throws Exception {
        var payload = new CompoundTag(); payload.putInt("phase", 2);
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, payload);
        assertTrue(LineagePlayerDataStore.read(root, "lineage-a", threads, UUID.randomUUID()).isEmpty());
        assertTrue(LineagePlayerDataStore.read(root, "lineage-a", new ResourceLocation("test", "other"), player).isEmpty());
    }

    @Test void refusesAnotherLineageAndOversizedFiles() throws Exception {
        var payload = new CompoundTag(); payload.putBoolean("known", true);
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, payload);
        assertThrows(IOException.class, () -> LineagePlayerDataStore.read(root, "lineage-b", threads, player));
        Path file = Files.walk(root).filter(Files::isRegularFile).findFirst().orElseThrow();
        Files.write(file, new byte[LineagePlayerDataStore.MAX_COMPRESSED_BYTES + 1]);
        assertThrows(IOException.class, () -> LineagePlayerDataStore.read(root, "lineage-a", threads, player));
    }

    @Test void compressedRecordCannotExceedDecodedBudgetOrReplaceExistingState() throws Exception {
        var original = new CompoundTag(); original.putInt("phase", 7);
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, original);
        Path file;
        try (var files = Files.walk(root)) {
            file = files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        byte[] originalBytes = Files.readAllBytes(file);
        var oversized = new CompoundTag();
        oversized.putByteArray("payload", new byte[LineagePlayerDataStore.MAX_DECODED_BYTES + 1]);
        var compressed = new ByteArrayOutputStream();
        NbtIo.writeCompressed(oversized, compressed);
        assertTrue(compressed.size() < LineagePlayerDataStore.MAX_COMPRESSED_BYTES);
        assertThrows(IOException.class, () -> LineagePlayerDataStore.decode(compressed.toByteArray()));
        assertThrows(IOException.class, () -> LineagePlayerDataStore.write(root, "lineage-a", threads, player, oversized));
        assertArrayEquals(originalBytes, Files.readAllBytes(file));
        assertEquals(original, LineagePlayerDataStore.read(root, "lineage-a", threads, player));
    }

    @Test void wrongTypeAtTheRecordPathIsNotAnEmptyDefault() throws Exception {
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, new CompoundTag());
        Path file;
        try (var files = Files.walk(root)) {
            file = files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        Files.delete(file);
        Files.createDirectory(file);
        assertThrows(IOException.class, () -> LineagePlayerDataStore.read(root, "lineage-a", threads, player));
        assertTrue(Files.isDirectory(file));
    }

    @Test void malformedPayloadDoesNotReadAsEmptyOrPermitOverwritingAuthority() throws Exception {
        LineagePlayerDataStore.write(root, "lineage-a", threads, player, new CompoundTag());
        Path file;
        try (var files = Files.walk(root)) {
            file = files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        assertTrue(LineagePlayerDataStore.read(root, "lineage-a", threads, player).isEmpty());
        var envelope = LineagePlayerDataStore.decode(Files.readAllBytes(file));
        envelope.remove("payload");
        for (boolean wrongType : new boolean[] {false, true}) {
            if (wrongType) envelope.putString("payload", "not a compound");
            NbtIo.writeCompressed(envelope, file.toFile());
            byte[] malformed = Files.readAllBytes(file);
            assertThrows(IOException.class, () -> LineagePlayerDataStore.read(root, "lineage-a", threads, player));
            assertThrows(IOException.class, () -> LineagePlayerDataStore.write(root, "lineage-a", threads, player, new CompoundTag()));
            assertArrayEquals(malformed, Files.readAllBytes(file));
        }
    }

    @Test void keysThatPreviouslyFlattenedTogetherKeepSeparateAuthority() throws Exception {
        var a = new ResourceLocation("threads", "discovery_visit");
        var b = new ResourceLocation("threads", "discovery/visit");
        var c = new ResourceLocation("threads_discovery", "visit");
        var x = new CompoundTag(); x.putInt("phase", 1);
        var y = new CompoundTag(); y.putInt("phase", 2);
        var z = new CompoundTag(); z.putInt("phase", 3);
        LineagePlayerDataStore.write(root, "lineage-a", a, player, x);
        LineagePlayerDataStore.write(root, "lineage-a", b, player, y);
        LineagePlayerDataStore.write(root, "lineage-a", c, player, z);
        assertEquals(x, LineagePlayerDataStore.read(root, "lineage-a", a, player));
        assertEquals(y, LineagePlayerDataStore.read(root, "lineage-a", b, player));
        assertEquals(z, LineagePlayerDataStore.read(root, "lineage-a", c, player));
    }

    @Test void onlyTheVerifiedOwnerCanImportAnUnkeyedExistingRecord() throws Exception {
        var a = new ResourceLocation("threads", "discovery_visit");
        var b = new ResourceLocation("threads", "discovery/visit");
        var payload = new CompoundTag(); payload.putInt("phase", 9);
        var legacy = new CompoundTag();
        legacy.putInt("schema", 1);
        legacy.putString("lineage", "lineage-a");
        legacy.putString("player", player.toString());
        legacy.put("payload", payload);
        Path old = root.resolve("lineage-player-data-v1/threads_discovery_visit/" + player + ".nbt");
        Files.createDirectories(old.getParent());
        NbtIo.writeCompressed(legacy, old.toFile());
        byte[] original = Files.readAllBytes(old);
        assertThrows(IOException.class, () -> LineagePlayerDataStore.read(root, "lineage-a", b, player));
        assertThrows(IOException.class, () -> LineagePlayerDataStore.write(root, "lineage-a", b, player, new CompoundTag()));
        assertEquals(payload, LineagePlayerDataStore.read(root, "lineage-a", a, player));
        var replacement = new CompoundTag(); replacement.putInt("phase", 10);
        LineagePlayerDataStore.write(root, "lineage-a", a, player, replacement);
        assertEquals(replacement, LineagePlayerDataStore.read(root, "lineage-a", a, player));
        assertArrayEquals(original, Files.readAllBytes(old));
    }

    @Test void rejectsUnsafeLineageIdentifiers() {
        assertThrows(IllegalArgumentException.class, () -> LineagePlayerDataStore.write(root, "../other", threads, player, new CompoundTag()));
    }
}
