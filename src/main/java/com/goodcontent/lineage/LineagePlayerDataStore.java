package com.goodcontent.lineage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

public final class LineagePlayerDataStore {
    static final int MAX_COMPRESSED_BYTES = 64 * 1024;
    static final int MAX_DECODED_BYTES = 2 * 1024 * 1024;
    private static final String DIRECTORY = "lineage-player-data-v2";
    private static final int SCHEMA = 2;
    // These are the inspected owners of unkeyed v1 records in the pack. Another
    // key with the same flattened path must not claim this legacy data.
    private static final Set<String> LEGACY_KEYS = Set.of("threads:discovery_visit",
            "unsolicited_advice:mail", "unsolicited_advice:starter_clipboard");

    private LineagePlayerDataStore() {}

    public static CompoundTag read(Path stateRoot, String lineageId, ResourceLocation key, UUID playerId) throws IOException {
        Path path = path(stateRoot, key, playerId);
        if (regularFileExists(path)) return readRecord(path, lineageId, key, playerId, false);
        String flattened = (key.getNamespace() + "_" + key.getPath()).replace('/', '_');
        Path legacy = stateRoot.resolve("lineage-player-data-v1").resolve(flattened).resolve(playerId + ".nbt");
        if (!regularFileExists(legacy)) return new CompoundTag();
        if (!LEGACY_KEYS.contains(key.toString())) throw new IOException("Unkeyed legacy lineage data requires explicit ownership recovery: " + key);
        return readRecord(legacy, lineageId, key, playerId, true);
    }

    private static boolean regularFileExists(Path path) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return false;
        }
        if (!attributes.isRegularFile()) throw new IOException("lineage player data is not a regular file");
        return true;
    }

    private static CompoundTag readRecord(Path path, String lineageId, ResourceLocation key, UUID playerId, boolean legacy) throws IOException {
        CompoundTag root;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            root = decode(input.readNBytes(MAX_COMPRESSED_BYTES + 1));
        }
        if (root.getInt("schema") != (legacy ? 1 : SCHEMA)) throw new IOException("unsupported lineage player data schema");
        if (!legacy && !key.toString().equals(root.getString("key"))) throw new IOException("lineage player data belongs to another key");
        if (!lineageId.equals(root.getString("lineage"))) throw new IOException("lineage player data belongs to another lineage");
        if (!playerId.toString().equals(root.getString("player"))) throw new IOException("lineage player data belongs to another player");
        if (!root.contains("payload", Tag.TAG_COMPOUND)) throw new IOException("lineage player data payload is not a compound");
        return root.getCompound("payload");
    }

    public static void write(Path stateRoot, String lineageId, ResourceLocation key, UUID playerId, CompoundTag payload) throws IOException {
        validateLineage(lineageId);
        Path path = path(stateRoot, key, playerId);
        // Revalidate existing authority before allowing a write. Old v1 bytes are left
        // alone, including when promoting an inspected provider's data to keyed v2.
        read(stateRoot, lineageId, key, playerId);
        var root = new CompoundTag();
        root.putInt("schema", SCHEMA);
        root.putString("key", key.toString());
        root.putString("lineage", lineageId);
        root.putString("player", playerId.toString());
        root.put("payload", payload.copy());
        byte[] bytes;
        try (var output = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, output);
            bytes = output.toByteArray();
        }
        // A compressed payload can fit 64 KiB and still exceed the decoded budget. Do not
        // allow a write the reader would subsequently reject to replace the previous state.
        decode(bytes);
        Files.createDirectories(path.getParent());
        Path partial = Files.createTempFile(path.getParent(), path.getFileName() + ".", ".partial");
        try {
            Files.write(partial, bytes);
            try {
                Files.move(partial, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(partial, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    static CompoundTag decode(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_COMPRESSED_BYTES) throw new IOException("lineage player data exceeds bounded size");
        byte[] expanded;
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            expanded = gzip.readNBytes(MAX_DECODED_BYTES + 1);
        }
        if (expanded.length > MAX_DECODED_BYTES) throw new IOException("decoded lineage player data exceeds bounded size");
        try (var data = new DataInputStream(new ByteArrayInputStream(expanded))) {
            CompoundTag decoded = NbtIo.read(data, new NbtAccounter(MAX_DECODED_BYTES));
            if (data.read() != -1) throw new IOException("lineage player data has trailing NBT bytes");
            return decoded;
        } catch (RuntimeException malformed) {
            throw new IOException("lineage player data has invalid or oversized NBT", malformed);
        }
    }

    private static Path path(Path stateRoot, ResourceLocation key, UUID playerId) {
        try {
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.toString().getBytes(StandardCharsets.UTF_8)));
            return stateRoot.resolve(DIRECTORY).resolve(digest).resolve(playerId + ".nbt");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Missing standard SHA-256 implementation", impossible);
        }
    }

    private static void validateLineage(String lineageId) {
        if (lineageId == null || !lineageId.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new IllegalArgumentException("invalid lineage ID");
        }
    }
}
