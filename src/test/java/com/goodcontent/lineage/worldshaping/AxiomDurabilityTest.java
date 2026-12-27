package com.goodcontent.lineage.worldshaping;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class AxiomDurabilityTest {
    @TempDir Path entities;

    @Test void releaseRequiresEveryNativeMobFlagToBeAbsentOrExactlyFalse() {
        var entity = new CompoundTag();
        assertTrue(AxiomDurability.releasedEntityFlags(entity));
        for (String flag : List.of("NoAI", "NoGravity", "Invulnerable")) {
            entity.putBoolean(flag, true);
            assertFalse(AxiomDurability.releasedEntityFlags(entity), flag);
            entity.putInt(flag, 0);
            assertFalse(AxiomDurability.releasedEntityFlags(entity), flag);
            entity.putBoolean(flag, false);
            assertTrue(AxiomDurability.releasedEntityFlags(entity), flag);
        }
    }

    @Test void nativeExternalChunkMustJoinDurabilityBarrier() throws Exception {
        ChunkPos small = new ChunkPos(-8, -17);
        ChunkPos large = new ChunkPos(-7, -17);
        Path region = entities.resolve("r.-1.-1.mca");
        Path sidecar = entities.resolve("c.-7.-17.mcc");
        try (RegionFile file = new RegionFile(region, entities, false)) {
            try (var out = file.getChunkDataOutputStream(small)) {
                NbtIo.write(new CompoundTag(), out);
            }
            byte[] fixture = new byte[1_200_000]; // Incompressible enough to overflow native inline sectors.
            new Random(713).nextBytes(fixture);
            var tag = new CompoundTag();
            tag.putByteArray("fixture", fixture);
            try (var out = file.getChunkDataOutputStream(large)) {
                NbtIo.write(tag, out);
            }
        }
        assertTrue(Files.isRegularFile(sidecar), "The native writer must have created a real external chunk");
        assertEquals(List.of(region), AxiomDurability.entityDurabilityFiles(entities, Set.of(small)));
        assertEquals(List.of(sidecar, region), AxiomDurability.entityDurabilityFiles(entities, Set.of(small, large)));
        Files.delete(sidecar);
        assertThrows(IOException.class, () -> AxiomDurability.entityDurabilityFiles(entities, Set.of(large)));
    }
}
