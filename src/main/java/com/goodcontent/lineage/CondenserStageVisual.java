package com.goodcontent.lineage;

import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** A visual hint, never persisted authority and never a reason to load a chunk. */
final class CondenserStageVisual {
    record Origin(ResourceKey<Level> level, BlockPos pos) {}
    private static final WeakHashMap<MinecraftServer, Origin> ORIGINS = new WeakHashMap<>();

    private CondenserStageVisual() {}

    static void start(ServerLevel level, BlockPos pos) {
        clear(level.getServer());
        ORIGINS.put(level.getServer(), new Origin(level.dimension(), pos.immutable()));
        update(level, pos, true);
    }

    static boolean matches(Origin expected, ResourceKey<Level> level, BlockPos pos) {
        return expected != null && expected.level().equals(level) && expected.pos().equals(pos);
    }

    static boolean pouring(ServerLevel level, BlockPos pos) {
        return matches(ORIGINS.get(level.getServer()), level.dimension(), pos);
    }

    static void clear(MinecraftServer server) {
        Origin prior = ORIGINS.remove(server);
        if (prior == null) return;
        ServerLevel level = server.getLevel(prior.level());
        if (level != null) update(level, prior.pos(), false);
    }

    private static void update(ServerLevel level, BlockPos pos, boolean value) {
        try {
            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof WorldCondenserBlockEntity condenser) condenser.setPouring(value);
        } catch (RuntimeException failure) {
            PrestigeMod.LOGGER.warn("Could not update the visual stage indicator at {}", pos, failure);
        }
    }
}
