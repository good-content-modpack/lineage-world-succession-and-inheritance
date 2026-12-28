package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PrestigeContractsTest {
    @TempDir Path temp;

    @Test void v5ContractsRoundTripExactly() throws Exception {
        Path lineagePath = temp.resolve("lineage-v5.tsv");
        var lineage = new PrestigeContracts.Lineage("lineage-abc", 3, 3);
        PrestigeContracts.writeLineage(lineagePath, lineage);
        assertEquals(lineage, PrestigeContracts.readLineage(lineagePath));
        var singleplayer = new PrestigeContracts.SingleplayerBinding("lineage-abc", 3);
        Path singleplayerPath = temp.resolve("singleplayer-lineage-v1.tsv");
        PrestigeContracts.writeSingleplayerBinding(singleplayerPath, singleplayer);
        assertEquals(singleplayer, PrestigeContracts.readSingleplayerBinding(singleplayerPath));
        Path inhabited = temp.resolve("world/data/lineage/successor-candidate-inhabited-v1.tsv");
        var candidate = new PrestigeContracts.CandidateInhabited("lineage-abc", "transaction-abc", 2);
        PrestigeContracts.writeCandidateInhabited(inhabited, candidate);
        assertEquals(candidate, PrestigeContracts.readCandidateInhabited(inhabited));
        assertEquals(inhabited, PrestigeCoordinator.successorCandidateInhabitedMarker(temp.resolve("world")));
        var staged = new PrestigeContracts.Staged("lineage-abc", 3,
                List.of("minecraft:plains", "minecraft:forest", "minecraft:meadow"), "Builder", "world");
        Path stagedPath = temp.resolve("control/staged-request-v5.tsv");
        PrestigeContracts.writeStaged(stagedPath, staged);
        assertEquals(staged, PrestigeContracts.readStaged(stagedPath));
        var reset = new PrestigeContracts.Reset("lineage-abc", 3, "transaction-abc", "world", 1L,
                List.of("minecraft:plains", "minecraft:forest"));
        Path resetPath = temp.resolve("control/reset-request-v5.tsv");
        PrestigeContracts.writeReset(resetPath, reset);
        assertEquals(reset, PrestigeContracts.readReset(resetPath));
        assertTrue(Files.notExists(resetPath.resolveSibling("reset-request-v5.tsv.partial")));
    }

    @Test void terminalGenerationCannotPublishOrReadResetButLastValidBaseRoundTrips() throws Exception {
        Path path = temp.resolve("reset-request-v5.tsv");
        var biomes = List.of("minecraft:plains");
        var last = new PrestigeContracts.Reset("lineage-abc", Long.MAX_VALUE - 1, "transaction-abc", "world", 1L, biomes);
        var exhausted = new PrestigeContracts.Reset("lineage-abc", Long.MAX_VALUE, "transaction-abc", "world", 1L, biomes);
        PrestigeContracts.writeReset(path, last);
        assertEquals(last, PrestigeContracts.readReset(path));
        byte[] good = Files.readAllBytes(path);
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.writeReset(path, exhausted));
        assertArrayEquals(good, Files.readAllBytes(path));
        String impossible = Files.readString(path).replace("base_generation\t" + (Long.MAX_VALUE - 1), "base_generation\t" + Long.MAX_VALUE);
        Files.writeString(path, impossible);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.readReset(path)).getMessage().contains("exhausted"));
        assertEquals(impossible, Files.readString(path));
    }

    @Test void failedPublicationLeavesOnlyPreexistingFilesAndCanRetry() throws Exception {
        Path target = temp.resolve("lineage-v5.tsv");
        Files.createDirectory(target);
        Path obstruction = target.resolve("keep");
        Files.writeString(obstruction, "leave intact");
        Path orphan = temp.resolve("lineage-v5.tsv.partial");
        Files.writeString(orphan, "unknown previous writer");
        var lineage = new PrestigeContracts.Lineage("lineage-abc", 3, 3);
        assertThrows(java.io.IOException.class, () -> PrestigeContracts.writeLineage(target, lineage));
        try (var entries = Files.list(temp)) {
            assertEquals(List.of("lineage-v5.tsv", "lineage-v5.tsv.partial"), entries.map(p -> p.getFileName().toString()).sorted().toList());
        }
        assertEquals("leave intact", Files.readString(obstruction));
        Files.delete(obstruction);
        Files.delete(target);
        PrestigeContracts.writeLineage(target, lineage);
        assertEquals(lineage, PrestigeContracts.readLineage(target));
        assertEquals("unknown previous writer", Files.readString(orphan));
    }

    @Test void uncertainPrestigeAuthorityDoesNotAuthorizeDiscard() throws Exception {
        Path marker = temp.resolve("reset-request-v5.tsv");
        assertFalse(PrestigeService.committedMarkerPresent(temp));
        Files.createSymbolicLink(marker, temp.resolve("not-mounted"));
        assertThrows(java.io.IOException.class, () -> PrestigeService.committedMarkerPresent(temp));
        assertTrue(Files.isSymbolicLink(marker));
        Path known = Files.writeString(temp.resolve("staged.tsv"), "staged contents");
        Path other = Files.createDirectory(temp.resolve("perk-state"));
        assertThrows(java.io.IOException.class, () -> PrestigeService.anyRecoveryArtifact(known, other));
        var permission = new java.nio.file.AccessDeniedException(known.toString());
        assertSame(permission, assertThrows(java.io.IOException.class, () -> PrestigeService.checkRecoverableSelection(
                PrestigeService.Recovery.DISCARD_STAGED, "staged", () -> { throw permission; })));
        assertEquals("staged contents", Files.readString(known));
        Path future = Files.writeString(temp.resolve("draft-v5.tsv"), "BC_PRESTIGE_DRAFT_V999\nnew rows\n");
        assertThrows(java.io.IOException.class, () -> PrestigeService.checkRecoverableSelection(
                PrestigeService.Recovery.DISCARD_DRAFT, "draft", () -> PrestigeContracts.readDraft(future)));
        assertEquals("BC_PRESTIGE_DRAFT_V999\nnew rows\n", Files.readString(future));
        assertEquals(PrestigeService.Recovery.DISCARD_STAGED, PrestigeService.checkRecoverableSelection(
                PrestigeService.Recovery.DISCARD_STAGED, "staged", () -> { throw new IllegalArgumentException("bad contract"); }).action());
    }

    @Test void preferencesRejectDuplicatesGapsAndOverflow() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.validateBiomes(List.of()));
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.validateBiomes(
                List.of("minecraft:plains", "minecraft:plains")));
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.validateBiomes(
                List.of("minecraft:plains", "minecraft:forest", "minecraft:meadow", "minecraft:taiga")));
        Path gapped = temp.resolve("gapped.tsv");
        Files.writeString(gapped, PrestigeContracts.DRAFT_MAGIC + "\nlineage\tlineage-abc\ngeneration\t0\n"
                + "biome_1\tminecraft:plains\nbiome_2\t-\nbiome_3\tminecraft:forest\nauthor\tBuilder\nworld\tworld\n");
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.readDraft(gapped));
    }

    @Test void successorAttemptRangeIsOneThroughEight() throws Exception {
        Path successor = temp.resolve("successor.tsv");
        writeSuccessor(successor, 8);
        assertEquals(8, PrestigeContracts.readSuccessor(successor).attempt());
        writeSuccessor(successor, 9);
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.readSuccessor(successor));
        writeSuccessor(successor, 0);
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.readSuccessor(successor));
    }

    @Test void healthResolvedBiomeMustMatchPreferenceAndActualSpawn() throws Exception {
        var successor = new PrestigeContracts.Successor("lineage-abc", 0, 1, "transaction-abc", 7,
                List.of("minecraft:plains", "minecraft:forest"), 1);
        assertDoesNotThrow(() -> PrestigeContracts.writeHealth(temp.resolve("health.tsv"), successor, 7,
                "minecraft:forest", "minecraft:forest", "world", true, true));
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.writeHealth(temp.resolve("bad.tsv"), successor, 7,
                "minecraft:meadow", "minecraft:meadow", "world", true, true));
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.writeHealth(temp.resolve("bad2.tsv"), successor, 7,
                "minecraft:forest", "minecraft:plains", "world", true, true));
        assertDoesNotThrow(() -> PrestigeContracts.writeHealth(temp.resolve("miss.tsv"), successor, 7,
                "-", "minecraft:plains", "world", true, false));
    }

    @Test void landingUsesTheFirstAvailableBlockAboveTheHeightmapHit() {
        var column = new net.minecraft.core.BlockPos(80, 0, -51);
        assertEquals(new net.minecraft.core.BlockPos(80, 64, -51), PrestigeCoordinator.surfaceFeet(column, 63, -64, 320));
        assertEquals(318, PrestigeCoordinator.surfaceFeet(column, 317, -64, 320).getY());
        assertNull(PrestigeCoordinator.surfaceFeet(column, 318, -64, 320), "headroom outside build height");
        assertNull(PrestigeCoordinator.surfaceFeet(column, -65, -64, 320), "empty-column sentinel is not a floor");
        assertNull(PrestigeCoordinator.surfaceFeet(column, Integer.MAX_VALUE, -64, 320));
    }

    @Test void successorPublicationRequiresAnUninhabitedCandidateAndFinalFeetMatch() {
        assertTrue(PrestigeCoordinator.isUnpublishedCandidate(true, true, true, 0));
        assertFalse(PrestigeCoordinator.isUnpublishedCandidate(false, true, true, 0));
        assertFalse(PrestigeCoordinator.isUnpublishedCandidate(true, false, true, 0));
        assertFalse(PrestigeCoordinator.isUnpublishedCandidate(true, true, false, 0));
        assertFalse(PrestigeCoordinator.isUnpublishedCandidate(true, true, true, 1));
        assertTrue(PrestigeCoordinator.selectedBiomeMatchesFinalFeet("minecraft:plains", "minecraft:plains"));
        assertFalse(PrestigeCoordinator.selectedBiomeMatchesFinalFeet("minecraft:plains", "minecraft:forest"));
    }

    @Test void anEarlierRequestCheckCannotAuthorizeAnotherAttemptAtPublication() throws Exception {
        Path path = temp.resolve("successor-request-v5.tsv");
        writeSuccessor(path, 1);
        var expected = PrestigeContracts.readSuccessor(path);
        assertTrue(PrestigeCoordinator.successorRequestMatches(path, expected));
        writeSuccessor(path, 2);
        assertFalse(PrestigeCoordinator.successorRequestMatches(path, expected));
        writeSuccessor(path, 1);
        Files.writeString(path, Files.readString(path).replace("successor_seed\t7", "successor_seed\t8"));
        assertFalse(PrestigeCoordinator.successorRequestMatches(path, expected));
        Files.delete(path);
        assertFalse(PrestigeCoordinator.successorRequestMatches(path, expected));
    }

    @Test void durableHabitationMarkerDisqualifiesEvenAnOtherwiseEmptySave() throws Exception {
        Path marker = PrestigeCoordinator.successorCandidateInhabitedMarker(temp.resolve("world"));
        assertTrue(PrestigeCoordinator.isUnpublishedCandidate(true, true, true, 0));
        assertTrue(PrestigeCoordinator.noHabitationMarker(marker));
        PrestigeContracts.writeCandidateInhabited(marker,
                new PrestigeContracts.CandidateInhabited("lineage-abc", "transaction-abc", 1));
        assertFalse(PrestigeCoordinator.noHabitationMarker(marker));
        Files.delete(marker);
        Files.createSymbolicLink(marker, marker.resolveSibling("unknown-volume"));
        assertThrows(java.io.IOException.class, () -> PrestigeCoordinator.noHabitationMarker(marker));
    }

    @Test void primaryHealthIsLastAndAnExistingResultCannotBeRequalified() throws Exception {
        Path health = temp.resolve("health-result-v5.tsv");
        Path perks = temp.resolve("perk-health-v3.tsv");
        assertThrows(java.io.IOException.class, () -> PrestigeCoordinator.publishHealthReceipts(health, () -> {
            throw new java.nio.file.AccessDeniedException(perks.toString());
        }, () -> Files.writeString(health, "healthy")));
        assertFalse(Files.exists(health));
        PrestigeCoordinator.publishHealthReceipts(health, () -> {
            Files.writeString(perks, "perks published");
            assertFalse(Files.exists(health));
        }, () -> Files.writeString(health, "healthy"));
        assertThrows(java.io.IOException.class, () -> PrestigeCoordinator.publishHealthReceipts(health,
                () -> fail("must not republish details of completed attempt"), () -> fail("must not overwrite primary")));
        assertEquals("healthy", Files.readString(health));
        assertEquals("perks published", Files.readString(perks));
    }

    @Test void firstGenerationUsesSafeTemperateDefaults() {
        assertTrue(PrestigeCoordinator.SAFE_TEMPERATE_DEFAULT_BIOMES.contains("minecraft:plains"));
        assertTrue(PrestigeCoordinator.SAFE_TEMPERATE_DEFAULT_BIOMES.contains("minecraft:forest"));
        assertFalse(PrestigeCoordinator.SAFE_TEMPERATE_DEFAULT_BIOMES.contains("minecraft:deep_dark"));
    }

    @Test void oldContractMagicIsRejected() throws Exception {
        Path old = temp.resolve("old-v4.tsv");
        Files.writeString(old, "BC_PRESTIGE_LINEAGE_V4\nlineage\tlineage-abc\ntotal_prestiges\t0\ngeneration\t0\n");
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.readLineage(old));
    }

    @Test void singleplayerBindingRejectsNegativeGeneration() {
        assertThrows(IllegalArgumentException.class, () -> PrestigeContracts.writeSingleplayerBinding(
                temp.resolve("binding.tsv"), new PrestigeContracts.SingleplayerBinding("lineage-abc", -1)));
    }

    @Test void cliBiomeArgumentsPreservePreferenceOrder() {
        assertEquals(List.of("minecraft:plains", "minecraft:forest", "minecraft:meadow"),
                PrestigeCoordinator.parseBiomeArguments(" minecraft:plains  minecraft:forest minecraft:meadow "));
        assertThrows(IllegalArgumentException.class, () -> PrestigeCoordinator.parseBiomeArguments(""));
        assertThrows(IllegalArgumentException.class, () -> PrestigeCoordinator.parseBiomeArguments(
                "minecraft:plains minecraft:forest minecraft:meadow minecraft:taiga"));
    }

    private static void writeSuccessor(Path path, int attempt) throws Exception {
        Files.writeString(path, PrestigeContracts.SUCCESSOR_MAGIC + "\nlineage\tlineage-abc\nbase_generation\t0\n"
                + "target_generation\t1\ntransaction\ttransaction-abc\nsuccessor_seed\t7\n"
                + "biome_1\tminecraft:plains\nbiome_2\t-\nbiome_3\t-\nattempt\t" + attempt + "\n");
    }
}
