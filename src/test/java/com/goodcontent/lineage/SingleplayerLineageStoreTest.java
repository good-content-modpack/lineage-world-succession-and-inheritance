package com.goodcontent.lineage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class SingleplayerLineageStoreTest {
    @TempDir Path temp;

    @Test void createsStableGenerationZeroBindingAndState() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");

        var first = SingleplayerLineageStore.open(global, world);
        var second = SingleplayerLineageStore.open(global, world);

        assertEquals(first, second);
        assertEquals(0, first.lineage().generation());
        assertEquals(0, first.lineage().totalPrestiges());
        assertTrue(first.lineage().lineageId().startsWith("lineage-"));
        assertTrue(Files.isRegularFile(world.resolve(
                "data/lineage/singleplayer-lineage-v1.tsv")));
        assertTrue(Files.isRegularFile(first.stateRoot().resolve("lineage-v5.tsv")));
    }

    @Test void independentWorldsDifferButInheritedBindingSharesLineageData() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path firstWorld = temp.resolve("game/saves/first");
        Path secondWorld = temp.resolve("game/saves/second");
        Path successorWorld = temp.resolve("game/saves/successor");
        var first = SingleplayerLineageStore.open(global, firstWorld);
        var second = SingleplayerLineageStore.open(global, secondWorld);
        assertNotEquals(first.lineage().lineageId(), second.lineage().lineageId());

        Path relativeBinding = Path.of("data/lineage/singleplayer-lineage-v1.tsv");
        Files.createDirectories(successorWorld.resolve(relativeBinding).getParent());
        Files.copy(firstWorld.resolve(relativeBinding), successorWorld.resolve(relativeBinding),
                StandardCopyOption.COPY_ATTRIBUTES);
        var successor = SingleplayerLineageStore.open(global, successorWorld);
        assertEquals(first, successor);

        var key = new ResourceLocation("threads", "threads");
        UUID player = UUID.fromString("12345678-1234-5678-9abc-def012345678");
        var payload = new CompoundTag();
        payload.putString("card", "world_remembers");
        LineagePlayerDataStore.write(first.stateRoot(), first.lineage().lineageId(), key, player, payload);
        assertEquals("world_remembers", LineagePlayerDataStore.read(successor.stateRoot(),
                successor.lineage().lineageId(), key, player).getString("card"));
    }

    @Test void creatingABindingCannotClobberExistingAuthority() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");
        var first = SingleplayerLineageStore.open(global, world);
        Path binding = world.resolve("data/lineage/singleplayer-lineage-v1.tsv");
        byte[] original = Files.readAllBytes(binding);

        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> PrestigeContracts.writeSingleplayerBinding(
                binding, new PrestigeContracts.SingleplayerBinding("lineage-second", 0)));
        assertArrayEquals(original, Files.readAllBytes(binding));
        assertEquals(first, SingleplayerLineageStore.open(global, world));
    }

    @Test void danglingBindingIsNotTreatedAsAbsent() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");
        Path binding = world.resolve("data/lineage/singleplayer-lineage-v1.tsv");
        Files.createDirectories(binding.getParent());
        Files.createSymbolicLink(binding, temp.resolve("unknown-binding"));

        assertThrows(IOException.class, () -> SingleplayerLineageStore.open(global, world));
        assertTrue(Files.isSymbolicLink(binding));
        try (var lineages = Files.list(global.resolve("singleplayer/lineages"))) {
            assertEquals(0, lineages.count());
        }
    }

    @Test void resumesTheSamePreparedIdentityBeforeAndAfterGlobalPublication() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");
        Path local = world.resolve("data/lineage");
        Path prepared = local.resolve(SingleplayerLineageStore.PREPARATION_FILE);
        var plan = new PrestigeContracts.SingleplayerBinding("lineage-prepared", 0);
        PrestigeContracts.writeSingleplayerBinding(prepared, plan);
        Path state = global.resolve("singleplayer/lineages/lineage-prepared");
        assertFalse(Files.exists(state));
        var first = SingleplayerLineageStore.open(global, world);
        assertEquals(state, first.stateRoot());
        assertEquals(plan.lineageId(), first.lineage().lineageId());
        Path binding = local.resolve("singleplayer-lineage-v1.tsv");
        Files.delete(binding); // Model interruption after the global write but before binding publication.
        assertEquals(first, SingleplayerLineageStore.open(global, world));
        assertEquals(first, SingleplayerLineageStore.open(global, world));
        try (var roots = Files.list(state.getParent())) { assertEquals(1, roots.count()); }
    }

    @Test void exactLegacyPartialCanRecoverButAmbiguousPartialsCannotAllocateAState() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");
        Path local = world.resolve("data/lineage");
        Path partial = local.resolve("singleplayer-lineage-v1.tsv.partial");
        var plan = new PrestigeContracts.SingleplayerBinding("lineage-interrupted", 0);
        PrestigeContracts.writeSingleplayerBinding(partial, plan);
        byte[] original = Files.readAllBytes(partial);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThrows(IOException.class, () -> SingleplayerLineageStore.open(global, world));
        }
        Path lineages = global.resolve("singleplayer/lineages");
        try (var roots = Files.list(lineages)) { assertEquals(0, roots.count()); }
        PrestigeContracts.writeLineage(lineages.resolve("lineage-interrupted/lineage-v5.tsv"),
                new PrestigeContracts.Lineage("lineage-interrupted", 0, 0));
        Path ambiguous = Files.writeString(local.resolve(".singleplayer-lineage-unaligned.partial"), "unknown");
        assertThrows(IOException.class, () -> SingleplayerLineageStore.open(global, world));
        assertEquals("unknown", Files.readString(ambiguous));
        Files.delete(ambiguous);
        assertEquals(plan.lineageId(), SingleplayerLineageStore.open(global, world).lineage().lineageId());
        assertArrayEquals(original, Files.readAllBytes(partial));
        try (var roots = Files.list(lineages)) { assertEquals(1, roots.count()); }
    }

    @Test void missingOrMismatchedDurableStateDoesNotCreateAReplacementLineage() throws Exception {
        Path global = temp.resolve("game/.lineage");
        Path world = temp.resolve("game/saves/first");
        var context = SingleplayerLineageStore.open(global, world);
        Files.delete(context.stateRoot().resolve("lineage-v5.tsv"));
        assertThrows(IOException.class, () -> SingleplayerLineageStore.open(global, world));

        PrestigeContracts.writeLineage(context.stateRoot().resolve("lineage-v5.tsv"),
                new PrestigeContracts.Lineage(context.lineage().lineageId(), 1, 1));
        assertThrows(IllegalStateException.class, () -> SingleplayerLineageStore.open(global, world));
    }
}
