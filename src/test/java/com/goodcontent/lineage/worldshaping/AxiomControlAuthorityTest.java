package com.goodcontent.lineage.worldshaping;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class AxiomControlAuthorityTest {
    @TempDir Path control;

    @Test void controlViewDoesNotParseLowerPrecedenceState() throws Exception {
        var draft = AxiomContracts.empty("lineage-test", 1, "world");
        var staged = draft.phase("staged", "");
        var reset = draft.phase("committed", "tx-approved");
        Path stage = control.resolve(WorldAxiomService.STAGED);
        Files.writeString(control.resolve("staged-request-v5.tsv"), "present");
        AxiomContracts.write(stage, staged);
        assertEquals(staged, WorldAxiomService.controlView(control, () -> { throw new IOException("malformed draft"); }));
        Files.writeString(stage, "malformed stage");
        AxiomContracts.write(control.resolve(WorldAxiomService.RESET), reset);
        Files.writeString(control.resolve("successor-request-v5.tsv"), "present");
        assertEquals(reset, WorldAxiomService.controlView(control, () -> { throw new IOException("malformed draft"); }));
        assertEquals("malformed stage", Files.readString(stage));
        Files.delete(control.resolve(WorldAxiomService.RESET));
        assertThrows(IOException.class, () -> WorldAxiomService.controlView(control, () -> draft));
    }

    @Test void unknownStartupAuthorityCannotLookLikeAbsentFirstBoot() throws Exception {
        Path snapshot = control.resolve("snapshot.json"), projection = control.resolve("projection.json"), request = control.resolve("request.tsv");
        assertEquals(new WorldAxiomService.StartupFiles(false, false, false), WorldAxiomService.checkedStartupFiles(snapshot, projection, request));
        for (Path candidate : new Path[]{snapshot, projection, request}) {
            Files.createSymbolicLink(candidate, control.resolve("unavailable"));
            assertThrows(IOException.class, () -> WorldAxiomService.checkedStartupFiles(snapshot, projection, request));
            assertTrue(Files.isSymbolicLink(candidate));
            Files.delete(candidate);
        }
    }
}
