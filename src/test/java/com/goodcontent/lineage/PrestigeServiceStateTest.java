package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class PrestigeServiceStateTest {
    private static final List<String> BIOMES = List.of("minecraft:plains", "minecraft:forest");

    @Test void stagedGenerationOneSnapshotDoesNotDependOnAnObsoleteDraft() {
        var lineage = new PrestigeContracts.Lineage("lineage-test", 1, 1);
        var staged = new PrestigeContracts.Staged("lineage-test", 1, BIOMES, "Builder", "world");
        var stagedBuild = new PrestigePerks.Build("lineage-test", 1,
                EnumSet.of(PrestigePerks.Perk.BIOME_SELECTION), BIOMES);
        var obsoleteDraft = new PrestigeContracts.Draft("lineage-test", 0, BIOMES, "Builder", "world");

        assertThrows(IllegalStateException.class, () -> PrestigeService.validateDraftSelection(
                lineage, "world", obsoleteDraft,
                new PrestigePerks.Build("lineage-test", 0, EnumSet.noneOf(PrestigePerks.Perk.class), BIOMES)));
        assertDoesNotThrow(() -> PrestigeService.validateStagedSelection(lineage, "world", staged, stagedBuild));
    }

    @Test void stagingRejectsConflictingValidDraftBiomePreferences() {
        var lineage = new PrestigeContracts.Lineage("lineage-test", 1, 1);
        var draft = new PrestigeContracts.Draft("lineage-test", 1, BIOMES, "Builder", "world");
        var perks = new PrestigePerks.Build("lineage-test", 1,
                EnumSet.of(PrestigePerks.Perk.BIOME_SELECTION), List.of("minecraft:plains"));
        assertThrows(IllegalStateException.class, () -> PrestigeService.validateDraftSelection(lineage, "world", draft, perks));
    }

    @Test void committedOrSuccessorMarkerStopsCancellationBeforeAnyDeletion(@TempDir Path control) throws Exception {
        var primary = Files.writeString(control.resolve("staged-request-v5.tsv"), "stage");
        var perks = Files.writeString(control.resolve("staged-perks-v2.tsv"), "perks");
        var axioms = Files.writeString(control.resolve("world-axiom-staged-v1.json"), "world laws");
        for (String marker : List.of("reset-request-v5.tsv", "successor-request-v5.tsv")) {
            Path owner = Files.writeString(control.resolve(marker), "other active owner");
            assertThrows(PrestigeService.Rejected.class, () -> PrestigeService.cancelStagedFiles(control, primary, perks, axioms));
            assertEquals("stage", Files.readString(primary));
            assertEquals("perks", Files.readString(perks));
            assertEquals("world laws", Files.readString(axioms));
            Files.delete(owner);
        }
        PrestigeService.cancelStagedFiles(control, primary, perks, axioms);
        assertFalse(Files.exists(primary));
        assertFalse(Files.exists(perks));
        assertFalse(Files.exists(axioms));
    }

    @Test void recoveryConsentMustMatchAllTargetBytesAndTheirLineage(@TempDir Path control) throws Exception {
        var staged = Files.writeString(control.resolve("staged-request-v5.tsv"), "invalid plan A");
        var perks = control.resolve("staged-perks-v2.tsv");
        String displayed = PrestigeService.recoveryFingerprint("lineage/4/world/staged", staged, perks);
        assertEquals(displayed, PrestigeService.recoveryFingerprint("lineage/4/world/staged", staged, perks));
        assertFalse(displayed.equals(PrestigeService.recoveryFingerprint("lineage/5/world/staged", staged, perks)));
        Files.writeString(perks, "new state");
        assertFalse(displayed.equals(PrestigeService.recoveryFingerprint("lineage/4/world/staged", staged, perks)));
        Files.delete(perks);
        Files.writeString(staged, "invalid plan B");
        assertFalse(displayed.equals(PrestigeService.recoveryFingerprint("lineage/4/world/staged", staged, perks)));
        Files.writeString(staged, "x".repeat(com.goodcontent.lineage.worldshaping.AxiomContracts.MAX_BYTES + 1));
        assertThrows(java.io.IOException.class, () -> PrestigeService.recoveryFingerprint("lineage/4/world/staged", staged, perks));
    }

    @Test void postCommitCleanupFailureKeepsTheSuccessMarkerAndDoesNotAbortOtherCleanup(@TempDir Path control) throws Exception {
        var reset = Files.writeString(control.resolve("reset-request-v5.tsv"), "durably published marker");
        var staged = Files.createDirectory(control.resolve("staged-request-v5.tsv"));
        var draft = Files.writeString(control.resolve("draft-v5.tsv"), "retired");
        var warned = new java.util.ArrayList<Path>();
        assertDoesNotThrow(() -> PrestigeService.retireCommittedControls(control, (path, failure) -> warned.add(path)));
        assertEquals(List.of(staged), warned);
        assertFalse(Files.exists(draft));
        assertEquals("durably published marker", Files.readString(reset));
    }

    @Test void installedResetCanRequestStopOnlyForItsExactCurrentSource() throws Exception {
        var lineage = new PrestigeContracts.Lineage("lineage-test", 1, 1);
        var reset = new PrestigeContracts.Reset("lineage-test", 1, "tx-approved", "world", 77L, BIOMES);
        var binding = new PrestigeContracts.WorldBinding("lineage-test", 1, "tx-approved", "world", 77L, BIOMES);
        var laws = com.goodcontent.lineage.worldshaping.AxiomContracts.empty("lineage-test", 1, "world").phase("committed", "tx-approved");
        assertDoesNotThrow(() -> PrestigeService.validateInstalledSource(reset, binding, laws, lineage, "world", 77L));
        assertThrows(java.io.IOException.class, () -> PrestigeService.validateInstalledSource(reset, binding, laws, lineage, "world", 78L));
        var unrelated = new PrestigeContracts.WorldBinding("lineage-test", 1, "tx-other", "world", 77L, BIOMES);
        assertThrows(java.io.IOException.class, () -> PrestigeService.validateInstalledSource(reset, unrelated, laws, lineage, "world", 77L));
        assertEquals("tx-approved", PrestigeService.commonTransaction("tx-approved", null, "tx-approved"));
        assertThrows(java.io.IOException.class, () -> PrestigeService.commonTransaction("tx-approved", "tx-other", null));
    }

    @Test void stagedSnapshotMustMatchCurrentGenerationAndBiomes() {
        var lineage = new PrestigeContracts.Lineage("lineage-test", 2, 2);
        var build = new PrestigePerks.Build("lineage-test", 2,
                EnumSet.of(PrestigePerks.Perk.BIOME_SELECTION), BIOMES);
        assertThrows(IllegalStateException.class, () -> PrestigeService.validateStagedSelection(lineage, "world",
                new PrestigeContracts.Staged("lineage-test", 1, BIOMES, "Builder", "world"), build));
        assertThrows(IllegalStateException.class, () -> PrestigeService.validateStagedSelection(lineage, "world",
                new PrestigeContracts.Staged("lineage-test", 2, List.of("minecraft:plains"), "Builder", "world"), build));
    }
}
