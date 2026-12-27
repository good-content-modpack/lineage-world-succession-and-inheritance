package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.mixin.AxiomPlayerListAccess;
import com.goodcontent.lineage.mixin.AxiomRegionFileStorageAccess;
import com.goodcontent.lineage.worldshaping.inheritance.InheritanceAdapters;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

/** A successful in-memory operation is not a durable receipt. Verify actual native saved records. */
public final class AxiomDurability {
    private AxiomDurability() {}
    public static void savePlayer(ServerPlayer player, String token) throws IOException {
        ((AxiomPlayerListAccess) player.server.getPlayerList()).worldAxioms$save(player);
        Path path = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getUUID() + ".dat");
        if (!Files.isRegularFile(path)) throw new IOException("Native player receipt was not saved; entitlement remains prepared");
        CompoundTag saved = NbtIo.readCompressed(path.toFile());
        if (saved == null || !saved.getCompound("ForgeData").getCompound("WorldAxiomClaims").getBoolean(token)) throw new IOException("Native player inventory/receipt flush was not confirmed");
        forceNativeFile(path);
    }
    public static void verifyEntities(ServerLevel level, BlockPos anchor, String id, String transaction) throws IOException {
        verifyEntities(level, anchor, id, transaction, false);
    }

    public static void verifyReleasedEntities(ServerLevel level, BlockPos anchor, String id, String transaction) throws IOException {
        verifyEntities(level, anchor, id, transaction, true);
    }

    private static void verifyEntities(ServerLevel level, BlockPos anchor, String id, String transaction, boolean released) throws IOException {
        Path directory = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("entities");
        List<String> slots = InheritanceAdapters.entitySlots(id);
        Map<UUID, Integer> counts = new HashMap<>(); Set<ChunkPos> chunks = new HashSet<>();
        for (int i = 0; i < slots.size(); i++) { counts.put(InheritanceAdapters.restoredUuid(transaction, id, slots.get(i)), 0); chunks.add(new ChunkPos(anchor.offset(i * 2, 0, 0))); }
        List<Path> nativeFiles = entityDurabilityFiles(directory, chunks);
        try (RegionFileStorage storage = AxiomRegionFileStorageAccess.worldAxioms$open(directory, false)) {
            for (ChunkPos pos : chunks) {
                CompoundTag saved = storage.read(pos);
                if (saved == null) throw new IOException("Native inheritance chunk entity record is missing");
                ListTag entities = saved.getList("Entities", Tag.TAG_COMPOUND);
                for (int i = 0; i < entities.size(); i++) {
                    CompoundTag entity = entities.getCompound(i);
                    if (entity.hasUUID("UUID") && counts.containsKey(entity.getUUID("UUID"))) {
                        if (released && !releasedEntityFlags(entity)) throw new IOException("Native inheritance release flags were not saved");
                        counts.compute(entity.getUUID("UUID"), (key, count) -> count + 1);
                    }
                }
            }
        }
        if (counts.values().stream().anyMatch(count -> count != 1)) throw new IOException("Native inheritance entities were not saved exactly once; receipt remains prepared");
        for (Path file : nativeFiles) forceNativeFile(file);
    }

    static boolean releasedEntityFlags(CompoundTag entity) {
        // Mob omits NoAI when false; flags must never be confused with malformed numeric tags.
        return off(entity, "NoAI") && off(entity, "Invulnerable") && off(entity, "NoGravity");
    }

    private static boolean off(CompoundTag entity, String flag) {
        return !entity.contains(flag) || (entity.contains(flag, Tag.TAG_BYTE) && entity.getByte(flag) == 0);
    }

    static List<Path> entityDurabilityFiles(Path directory, Set<ChunkPos> chunks) throws IOException {
        Set<Path> regions = new HashSet<>(), externalFiles = new HashSet<>();
        for (ChunkPos pos : chunks) {
            Path region = directory.resolve("r." + (pos.x >> 5) + "." + (pos.z >> 5) + ".mca");
            if (!Files.isRegularFile(region, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Native inheritance entity region was not flushed");
            if (usesExternalChunk(region, pos)) {
                Path external = directory.resolve("c." + pos.x + "." + pos.z + ".mcc");
                if (!Files.isRegularFile(external, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Native inheritance external chunk is missing or unsafe");
                externalFiles.add(external);
            }
            regions.add(region);
        }
        // Force external content before the region file whose header points to it.
        List<Path> files = new ArrayList<>(externalFiles);
        files.addAll(regions);
        return List.copyOf(files);
    }

    private static boolean usesExternalChunk(Path region, ChunkPos chunk) throws IOException {
        // The 1.20.1 Anvil location table contains the sector offset (high 24 bits)
        // and sector count (low 8 bits). A chunk stream has a four-byte length
        // followed by a version byte whose high bit indicates an external stream.
        try (var channel = FileChannel.open(region, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             var input = new DataInputStream(Channels.newInputStream(channel))) {
            int index = (chunk.x & 31) + 32 * (chunk.z & 31);
            channel.position(4L * index);
            int location = input.readInt();
            int sector = location >>> 8;
            if (sector < 2 || (location & 255) == 0) throw new IOException("Native inheritance chunk has no valid region location");
            channel.position(4096L * sector);
            if (input.readInt() < 1) throw new IOException("Native inheritance chunk has an invalid region length");
            return (input.readUnsignedByte() & 128) != 0;
        }
    }

    private static void forceNativeFile(Path path) throws IOException {
        // Readback alone can observe the OS page cache. Force both content and
        // the native rename/directory entry before advancing our durable WAL.
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) { file.force(true); }
        try (FileChannel parent = FileChannel.open(path.toAbsolutePath().getParent(), StandardOpenOption.READ)) { parent.force(true); }
    }
}
