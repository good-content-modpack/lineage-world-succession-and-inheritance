package com.goodcontent.lineage;

import com.goodcontent.lineage.worldshaping.AxiomContracts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PrestigeCommitIntentTest {
    private static final PrestigeContracts.Lineage LINEAGE = new PrestigeContracts.Lineage("lineage-test", 2, 2);
    private static final String WORLD = "source";
    private static final long SEED = 17L;

    private record Fileset(Path control, Path intent, List<Path> outputs, List<Path> staged, List<byte[]> bytes,
                           PrestigeCommitIntent desired) {
        static Fileset create(Path root) throws IOException {
            Path control = Files.createDirectories(root.resolve("control"));
            var outputs = List.of(control.resolve("world-axiom-reset-v1.json"), control.resolve("reset-perks-v2.tsv"),
                    root.resolve("data/lineage/reset-binding-v5.tsv"), control.resolve("reset-request-v5.tsv"));
            var staged = List.of(Files.writeString(control.resolve("world-axiom-staged-v1.json"), "staged laws"),
                    Files.writeString(control.resolve("staged-perks-v2.tsv"), "staged perks"),
                    Files.writeString(control.resolve("staged-request-v5.tsv"), "staged request"));
            var biomes = List.of("minecraft:plains");
            var reset = new PrestigeContracts.Reset(LINEAGE.lineageId(), LINEAGE.generation(), "tx-test", WORLD, SEED, biomes);
            var laws = AxiomContracts.empty(LINEAGE.lineageId(), LINEAGE.generation(), WORLD).phase("committed", reset.transactionId());
            var perks = new PrestigePerks.Build(LINEAGE.lineageId(), LINEAGE.generation(),
                    EnumSet.noneOf(PrestigePerks.Perk.class), biomes);
            var binding = new PrestigeContracts.WorldBinding(reset.lineageId(), reset.baseGeneration(), reset.transactionId(), WORLD, SEED, biomes);
            var bytes = List.of(AxiomContracts.encode(laws), PrestigePerks.resetBytes(perks, reset.transactionId()),
                    PrestigeContracts.worldBindingBytes(binding), PrestigeContracts.resetBytes(reset));
            return new Fileset(control, PrestigeCommitIntent.path(control, LINEAGE), outputs, staged, bytes, PrestigeCommitIntent.of(reset, bytes));
        }

        PrestigeCommitIntent reopen() throws IOException { return PrestigeCommitIntent.read(intent, LINEAGE, WORLD, SEED); }
        void publish(PrestigeCommitIntent.AfterOperation after) throws IOException {
            PrestigeCommitIntent.publish(intent, reopen(), desired, false, outputs, bytes, after);
        }
        void cancel(PrestigeCommitIntent.AfterOperation after) throws IOException {
            PrestigeCommitIntent.cancel(control, intent, reopen(), outputs, staged, after);
        }
    }

    private static PrestigeCommitIntent.AfterOperation stopAfter(Path boundary) {
        return path -> { if (boundary.equals(path)) throw new IOException("injected interruption after " + path.getFileName()); };
    }

    @Test void everyPublicationBoundaryCanBeResumedFromDisk(@TempDir Path root) throws Exception {
        for (int boundary = 0; boundary < 5; boundary++) {
            var files = Fileset.create(root.resolve("resume-" + boundary));
            Path interrupted = boundary == 0 ? files.intent : files.outputs.get(boundary - 1);
            assertThrows(IOException.class, () -> files.publish(stopAfter(interrupted)));
            assertEquals(files.desired, files.reopen());
            assertEquals(boundary == 4, PrestigeService.committedMarkerPresent(files.control));
            files.publish(PrestigeCommitIntent.NONE);
            for (int i = 0; i < files.outputs.size(); i++) assertArrayEquals(files.bytes.get(i), Files.readAllBytes(files.outputs.get(i)));
            assertThrows(PrestigeService.Rejected.class, () -> files.cancel(PrestigeCommitIntent.NONE));
        }
    }

    @Test void cancellationClearsOnlyItsOwnedOutputsBeforeFinalMarker(@TempDir Path root) throws Exception {
        for (int boundary = 0; boundary < 4; boundary++) {
            var files = Fileset.create(root.resolve("cancel-" + boundary));
            Path interrupted = boundary == 0 ? files.intent : files.outputs.get(boundary - 1);
            assertThrows(IOException.class, () -> files.publish(stopAfter(interrupted)));
            Path unrelated = Files.writeString(files.control.resolve("unrelated-prior-binding.tsv"), "prior");
            files.cancel(PrestigeCommitIntent.NONE);
            for (Path path : files.outputs) assertFalse(Files.exists(path));
            for (Path path : files.staged) assertFalse(Files.exists(path));
            assertNull(files.reopen());
            assertEquals("prior", Files.readString(unrelated));
        }
    }

    @Test void interruptedCancellationCannotTurnBackIntoCommit(@TempDir Path root) throws Exception {
        for (int boundary = 0; boundary < 7; boundary++) {
            var files = Fileset.create(root.resolve("retry-cancel-" + boundary));
            assertThrows(IOException.class, () -> files.publish(stopAfter(files.outputs.get(2))));
            Path interrupted = boundary == 0 ? files.intent
                    : boundary <= 3 ? files.outputs.get(boundary - 1) : files.staged.get(boundary - 4);
            assertThrows(IOException.class, () -> files.cancel(stopAfter(interrupted)));
            assertTrue(files.reopen().cancelling());
            assertThrows(IOException.class, () -> files.publish(PrestigeCommitIntent.NONE));
            assertFalse(PrestigeService.committedMarkerPresent(files.control));
            files.cancel(PrestigeCommitIntent.NONE);
            for (Path path : files.outputs) assertFalse(Files.exists(path));
            for (Path path : files.staged) assertFalse(Files.exists(path));
            assertNull(files.reopen());
        }
    }

    @Test void unprovenPriorBindingNeverBecomesCancelableEvenIfItMatches(@TempDir Path root) throws Exception {
        var files = Fileset.create(root);
        Path binding = files.outputs.get(2);
        Files.createDirectories(binding.getParent());
        Files.write(binding, files.bytes.get(2));
        assertThrows(IOException.class, () -> files.publish(PrestigeCommitIntent.NONE));
        assertThrows(IOException.class, () -> files.cancel(PrestigeCommitIntent.NONE));
        assertNull(files.reopen());
        assertArrayEquals(files.bytes.get(2), Files.readAllBytes(binding));
        assertTrue(Files.exists(files.staged.get(2)));
        PrestigeCommitIntent.publish(files.intent, null, files.desired, true, files.outputs, files.bytes, PrestigeCommitIntent.NONE);
        assertNull(files.reopen());
        assertArrayEquals(files.bytes.get(2), Files.readAllBytes(binding));
    }

    @Test void changedBindingAndCopiedIntentFailClosedBeforeDeletingAnyOutput(@TempDir Path root) throws Exception {
        var files = Fileset.create(root);
        assertThrows(IOException.class, () -> files.publish(stopAfter(files.outputs.get(2))));
        Path binding = files.outputs.get(2);
        Files.writeString(binding, "prior binding from a different save");
        assertThrows(IOException.class, () -> files.cancel(PrestigeCommitIntent.NONE));
        assertThrows(IOException.class, () -> files.publish(PrestigeCommitIntent.NONE));
        assertEquals("prior binding from a different save", Files.readString(binding));
        assertArrayEquals(files.bytes.get(0), Files.readAllBytes(files.outputs.get(0)));
        assertArrayEquals(files.bytes.get(1), Files.readAllBytes(files.outputs.get(1)));
        assertThrows(IOException.class, () -> PrestigeCommitIntent.read(files.intent, LINEAGE, WORLD, SEED + 1));
        var next = new PrestigeContracts.Lineage(LINEAGE.lineageId(), 3, 3);
        assertThrows(IOException.class, () -> PrestigeCommitIntent.read(files.intent, next, WORLD, SEED));
    }
}
