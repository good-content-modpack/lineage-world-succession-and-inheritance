package com.goodcontent.lineage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class SchematicDownloadStore {
    public enum Status { SAVED, PRESENT }
    public record Result(Status status, Path path) {}
    private SchematicDownloadStore() {}
    @FunctionalInterface interface StageWriter { void write(Path stage, byte[] data) throws IOException; }

    public static Result save(Path gameDirectory, String author, String name, String expectedHash, byte[] data) throws IOException {
        return save(gameDirectory, author, name, expectedHash, data, SchematicDownloadStore::writeStage);
    }

    static Result save(Path gameDirectory, String author, String name, String expectedHash, byte[] data, StageWriter writer) throws IOException {
        List<String> candidates = candidates(author, name, expectedHash);
        if (data == null || data.length < 2 || data.length > SchematicLibrary.MAX_BYTES || !hash(data).equals(expectedHash)) {
            throw new IOException("download size or hash mismatch");
        }
        Path game = gameDirectory.toRealPath();
        Path directory = game.resolve("schematics");
        try { Files.createDirectory(directory); } catch (FileAlreadyExistsException ignored) { }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("unsafe schematic download directory");
        List<String> unoccupied = new ArrayList<>();
        for (String candidate : candidates) {
            try {
                if (matches(game, candidate, expectedHash)) return new Result(Status.PRESENT, directory.resolve(candidate));
            } catch (NoSuchFileException absent) { unoccupied.add(candidate); }
            catch (IllegalArgumentException | IOException occupiedOrUnreadable) {
                // Nonregular, aliased, oversized and unreadable entries retain their names.
            }
        }
        for (String candidate : unoccupied) {
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("schematic download directory changed");
            Path target = directory.resolve(candidate);
            try {
                publish(directory, target, data, writer);
                return new Result(Status.SAVED, target);
            } catch (FileAlreadyExistsException occupied) {
                try { if (matches(game, candidate, expectedHash)) return new Result(Status.PRESENT, target); }
                catch (IllegalArgumentException | IOException unreadable) { /* Never overwrite the concurrent owner. */ }
            }
        }
        throw new IOException("all deterministic hash-suffixed schematic names are occupied");
    }

    private static void publish(Path directory, Path target, byte[] data, StageWriter writer) throws IOException {
        Path stage = Files.createTempFile(directory, ".lineage-download-", ".partial");
        Throwable failure = null;
        try {
            writer.write(stage, data);
            try (var input = Files.newInputStream(stage, LinkOption.NOFOLLOW_LINKS)) {
                if (!Arrays.equals(input.readNBytes(data.length), data) || input.read() != -1)
                    throw new IOException("staged schematic bytes do not match the download");
            }
            // ATOMIC_MOVE may replace an existing target even without REPLACE_EXISTING.
            // Link a complete same-directory file or fail closed if the provider cannot do that.
            try { Files.createLink(target, stage); }
            catch (UnsupportedOperationException error) { throw new IOException("filesystem cannot publish a schematic without clobbering local files", error); }
        } catch (IOException | RuntimeException error) {
            failure = error;
            throw error;
        } finally {
            try { Files.deleteIfExists(stage); }
            catch (IOException cleanup) {
                if (failure != null) failure.addSuppressed(cleanup);
                else throw cleanup;
            }
        }
    }

    private static void writeStage(Path stage, byte[] data) throws IOException {
        try (FileChannel channel = FileChannel.open(stage, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            ByteBuffer bytes = ByteBuffer.wrap(data);
            while (bytes.hasRemaining()) channel.write(bytes);
            channel.force(true);
        }
    }

    public static boolean contains(Path gameDirectory, String author, String name, String expectedHash) {
        if (!SchematicLibrary.validDigest(expectedHash)) return false;
        final List<String> candidates;
        try { candidates = candidates(author, name, expectedHash); }
        catch (IllegalArgumentException error) { return false; }
        for (String candidate : candidates) {
            try {
                if (matches(gameDirectory, candidate, expectedHash)) return true;
            } catch (IllegalArgumentException | IOException absentOrUnreadable) { /* Try the next name. */ }
        }
        return false;
    }

    private static boolean matches(Path game, String candidate, String expectedHash) throws IOException {
        return hash(SchematicLocalStore.readCandidate(game, candidate)).equals(expectedHash);
    }

    private static List<String> candidates(String author, String name, String hash) {
        SchematicLibrary.entryId(hash, author);
        if (!SchematicLibrary.safeFileName(name)) throw new IllegalArgumentException("invalid schematic filename");
        String stem = name.substring(0, name.length() - 4);
        List<String> names = new ArrayList<>();
        names.add(name);
        for (int length : new int[]{8, 12, 16, 64}) names.add(stem + "-" + author + "-" + hash.substring(0, length) + ".nbt");
        return names;
    }

    public static String hash(byte[] data) { return SchematicLibrary.sha256(data); }
}
