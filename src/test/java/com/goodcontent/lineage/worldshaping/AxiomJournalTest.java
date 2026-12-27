package com.goodcontent.lineage.worldshaping;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class AxiomJournalTest {
    @TempDir Path root;

    private static final AxiomContracts.Build BUILD = AxiomContracts.empty("lineage-fixture", 1, "world-fixture")
            .phase("committed", "tx-fixture");

    @Test void reopensOrdinaryPreparedAndCompletedReceipts() throws Exception {
        Path path = root.resolve("journal.json");
        var journal = AxiomJournal.open(path, BUILD);
        var position = new BlockPos(-15, 70, 20);
        journal.prepare("world", "", "minecraft:overworld", position);
        var prepared = AxiomJournal.open(path, BUILD);
        assertEquals(position, prepared.receipt("world").anchor());
        assertFalse(prepared.completed("world"));
        prepared.complete("world");
        assertTrue(AxiomJournal.open(path, BUILD).completed("world"));
    }

    @Test void failedPublicationDoesNotAdvanceInMemoryReceipt() throws Exception {
        Path path = root.resolve("journal.json");
        var journal = AxiomJournal.open(path, BUILD);
        Files.createDirectory(path);
        var position = new BlockPos(1, 70, 3);
        assertThrows(IOException.class, () -> journal.prepare("world", "", "minecraft:overworld", position));
        assertNull(journal.receipt("world"));
        Files.delete(path);
        journal.prepare("world", "", "minecraft:overworld", position);
        var previous = Files.move(path, root.resolve("saved-prepared.json"));
        Files.createDirectory(path);
        assertThrows(IOException.class, () -> journal.complete("world"));
        assertFalse(journal.completed("world"));
        Files.delete(path);
        Files.move(previous, path);
        assertFalse(AxiomJournal.open(path, BUILD).completed("world"));
        journal.complete("world");
        assertTrue(AxiomJournal.open(path, BUILD).completed("world"));
    }

    @Test void inheritanceReceiptRequiresACanonicalActorAndExactInRangeCoordinates() throws Exception {
        Path path = root.resolve("journal.json");
        String inheritance = AxiomCatalog.inheritance().iterator().next();
        var build = new AxiomContracts.Build("committed", BUILD.lineage(), 1, 0, BUILD.transaction(), BUILD.sourceWorld(),
                java.util.Set.of(inheritance), java.util.Map.of(), java.util.Map.of(), java.util.Map.of());
        var actor = java.util.UUID.randomUUID().toString();
        AxiomJournal.open(path, build).prepare(inheritance, actor, "minecraft:overworld", new BlockPos(1, 70, 2));
        String valid = Files.readString(path);
        assertEquals(actor, AxiomJournal.open(path, build).receipt(inheritance).actor());
        for (String invalid : List.of(valid.replace(actor, ""), valid.replace(actor, "1-1-1-1-1"),
                valid.replace("\"y\": 70", "\"y\": 70.5"), valid.replace("\"y\": 70", "\"y\": 4294967366"),
                valid.replace("\"y\": 70", "\"y\": 4097"))) {
            assertNotEquals(valid, invalid);
            Files.writeString(path, invalid);
            assertThrows(IOException.class, () -> AxiomJournal.open(path, build));
            assertEquals(invalid, Files.readString(path));
        }
    }

    @Test void ambiguousReceiptsCannotAuthorizeReplayOrBeRewritten() throws Exception {
        Path path = root.resolve("journal.json");
        String header = "{\"schema\":\"world_axiom_journal_v1\",\"transaction\":\"tx-fixture\",\"build_sha256\":\""
                + AxiomContracts.digest(BUILD) + "\",\"receipts\":";
        String body = "\"actor\":\"\",\"dimension\":\"minecraft:overworld\",\"x\":1,\"y\":70,\"z\":2";
        String prepared = "{\"state\":\"prepared\"," + body + "}";
        String applied = "{\"state\":\"applied\"," + body + "}";
        for (String contents : List.of(
                header + "{},\"receipts\":{\"world\":" + applied + "}}",
                header + "{\"world\":" + applied + ",\"world\":" + prepared + "}}",
                header + "{\"world\":{\"state\":\"applied\",\"state\":\"prepared\"," + body + "}}")) {
            Files.writeString(path, contents);
            IOException failure = assertThrows(IOException.class, () -> AxiomJournal.open(path, BUILD));
            assertNotNull(failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("Duplicate contract JSON key"));
            assertEquals(contents, Files.readString(path));
        }
    }
}
