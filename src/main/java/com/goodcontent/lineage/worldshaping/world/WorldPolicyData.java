package com.goodcontent.lineage.worldshaping.world;

import com.goodcontent.lineage.PrestigeContracts;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;

/** Saved with the successor world, never in the editable lineage draft. */
public final class WorldPolicyData extends SavedData {
    static final String KEY = "lineage_axiom_world_v1";
    WorldPolicyData() {}
    private CompoundTag journal = new CompoundTag();
    static WorldPolicyData get(ServerLevel level, boolean newSuccessor) {
        if (!level.dimension().equals(Level.OVERWORLD)) throw new IllegalArgumentException("World policy journal belongs to the overworld");
        try {
            return get(level.getDataStorage(), level.getServer().getWorldPath(LevelResource.ROOT), newSuccessor);
        } catch (IOException error) {
            throw new UncheckedIOException("World policy journal unavailable; nothing will be applied", error);
        }
    }
    static WorldPolicyData get(DimensionDataStorage storage, Path world, boolean newSuccessor) throws IOException {
        Path path = world.resolve("data").resolve(KEY + ".dat");
        boolean existed = PrestigeContracts.regularFileOrAbsent(path);
        WorldPolicyData loaded = storage.get(WorldPolicyData::load, KEY);
        if (loaded != null) return loaded;
        // Forge reports loader errors as null as well as absent. Refuse to create a
        // replacement when bytes existed or appeared rather than applying a policy twice.
        if (existed || PrestigeContracts.regularFileOrAbsent(path)) throw new IOException("Existing world policy journal could not be loaded");
        if (!newSuccessor) throw new IOException("Promoted world is missing its world policy journal");
        WorldPolicyData created = new WorldPolicyData();
        storage.set(KEY, created);
        return created;
    }
    private static WorldPolicyData load(CompoundTag tag) {
        if (!tag.contains("version", Tag.TAG_INT) || tag.getInt("version") != 1 || !tag.contains("journal", Tag.TAG_COMPOUND)) {
            throw new IllegalStateException("Unknown or malformed world policy journal");
        }
        var journal = tag.getCompound("journal");
        requireOwner(journal);
        WorldPolicyData data = new WorldPolicyData();
        data.journal = journal.copy();
        return data;
    }
    private static String requireOwner(CompoundTag journal) {
        if (!journal.contains("transaction", Tag.TAG_STRING)) throw new IllegalStateException("World policy receipt is missing its transaction");
        String owner = journal.getString("transaction");
        PrestigeContracts.validateId("world policy transaction", owner);
        return owner;
    }
    CompoundTag entry(String transaction) {
        PrestigeContracts.validateId("world policy transaction", transaction);
        if (!journal.isEmpty() && !requireOwner(journal).equals(transaction))
            throw new IllegalStateException("Successor already belongs to another transaction");
        journal.putString("transaction", transaction);
        setDirty();
        return journal;
    }
    @Override public CompoundTag save(CompoundTag tag) {
        tag.putInt("version", 1);
        tag.put("journal", journal.copy());
        return tag;
    }
}
