package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PrestigeArchiveVerifierTest {
    @TempDir Path temp;

    @Test void verifiesTheCanonicalSupervisorArchiveManifestName() throws Exception {
        assertEquals("lineage-world-succession-and-inheritance-archive-manifest-v1.tsv", PrestigeArchiveVerifier.MANIFEST_NAME);
        byte[] level = "level".getBytes(StandardCharsets.UTF_8);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(level));
        byte[] manifest = ("BC_PRESTIGE_ARCHIVE_V1\n"
                + "lineage\tlineage-test\n"
                + "transaction\ttransaction-test\n"
                + "file_count\t1\n"
                + "file\tbGV2ZWwuZGF0\t" + level.length + "\t" + digest + "\n")
                .getBytes(StandardCharsets.UTF_8);
        Path archive = temp.resolve("prestige.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry(PrestigeArchiveVerifier.MANIFEST_NAME));
            zip.write(manifest);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("world/level.dat"));
            zip.write(level);
            zip.closeEntry();
        }

        assertDoesNotThrow(() -> PrestigeArchiveVerifier.main(new String[] {
                "verify", archive.toString(), "lineage-test", "transaction-test"
        }));
    }

    @Test void generatorUsesTheSameOrderingContractAsTheVerifier() throws Exception {
        Path world = temp.resolve("world");
        Files.createDirectories(world.resolve("nested"));
        for (String relative : List.of("level.dat", "a.dat", "B.dat", "_.dat", "nested/z.dat", "é.dat")) {
            Path file = world.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, relative, StandardCharsets.UTF_8);
        }
        Path manifest = temp.resolve("manifest.tsv");

        PrestigeArchiveVerifier.generateManifest(world, manifest, "lineage-test", "transaction-test");

        assertDoesNotThrow(() -> PrestigeArchiveVerifier.validateManifest(Files.readAllBytes(manifest)));
        List<String> decoded = Files.readAllLines(manifest, StandardCharsets.UTF_8).subList(4, 10).stream()
                .map(line -> new String(java.util.Base64.getUrlDecoder().decode(line.split("\\t")[1]), StandardCharsets.UTF_8))
                .toList();
        assertEquals(List.of("B.dat", "_.dat", "a.dat", "level.dat", "nested/z.dat", "é.dat"), decoded);
    }

    @Test void verifierRejectsLocaleSortedInsteadOfJavaSortedPaths() throws Exception {
        byte[] level = "level".getBytes(StandardCharsets.UTF_8);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(level));
        byte[] manifest = ("BC_PRESTIGE_ARCHIVE_V1\n"
                + "lineage\tlineage-test\n"
                + "transaction\ttransaction-test\n"
                + "file_count\t2\n"
                + "file\tYS5kYXQ\t" + level.length + "\t" + digest + "\n"
                + "file\tQS5kYXQ\t" + level.length + "\t" + digest + "\n")
                .getBytes(StandardCharsets.UTF_8);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PrestigeArchiveVerifier.validateManifest(manifest));
        assertEquals("manifest paths are not sorted", error.getMessage());
    }

    @Test void parserRejectsOversizedLinesAndUnmatchedRowCounts() {
        String header = "BC_PRESTIGE_ARCHIVE_V1\nlineage\tlineage-test\ntransaction\ttransaction-test\n";
        String levelRow = "file\tbGV2ZWwuZGF0\t1\t" + "0".repeat(64) + "\n";
        IllegalArgumentException oversized = assertThrows(IllegalArgumentException.class, () ->
                PrestigeArchiveVerifier.validateManifest((header + "file_count\t1\n"
                        + "\t".repeat(PrestigeArchiveVerifier.MAX_MANIFEST_LINE_BYTES + 1) + "\n")
                        .getBytes(StandardCharsets.UTF_8)));
        assertEquals("archive manifest line exceeds size limit", oversized.getMessage());

        for (String invalid : List.of(header + "file_count\t2147483647\n" + levelRow,
                header + "file_count\t1\n" + levelRow + "\n".repeat(1024 * 1024))) {
            IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class, () ->
                    PrestigeArchiveVerifier.validateManifest(invalid.getBytes(StandardCharsets.UTF_8)));
            assertEquals("manifest file_count does not match rows", mismatch.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> PrestigeArchiveVerifier.validateManifest(
                (header + "file_count\t1\n" + levelRow.stripTrailing()).getBytes(StandardCharsets.UTF_8)));
        assertDoesNotThrow(() -> PrestigeArchiveVerifier.validateManifest(
                (header + "file_count\t1\n" + levelRow).getBytes(StandardCharsets.UTF_8)));
    }

    @Test void digestRequiresTheActualStreamLengthToMatchTheManifest() throws Exception {
        byte[] bytes = {1, 2, 3};
        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        assertEquals(expected, PrestigeArchiveVerifier.sha256(new ByteArrayInputStream(bytes), 3, "level.dat"));
        assertThrows(IOException.class, () ->
                PrestigeArchiveVerifier.sha256(new ByteArrayInputStream(bytes), 4, "level.dat"));
        var oversized = new ByteArrayInputStream(new byte[200_000]);
        assertThrows(IOException.class, () -> PrestigeArchiveVerifier.sha256(oversized, 3, "level.dat"));
        assertEquals(199_996, oversized.available(), "Only one byte beyond the advertised length may be read");
    }

    @Test void generatorDoesNotWriteAnywhereInTheSourceWorld() throws Exception {
        Path world = temp.resolve("saves/world");
        Path region = Files.createDirectories(world.resolve("region"));
        byte[] level = {1, 2, 3};
        byte[] chunk = {4, 5, 6};
        Path levelFile = Files.write(world.resolve("level.dat"), level);
        Path regionFile = Files.write(region.resolve("r.0.0.mca"), chunk);
        Path newManifest = region.resolve("manifest.tsv");
        for (Path output : List.of(levelFile, regionFile, newManifest)) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> PrestigeArchiveVerifier.generateManifest(world, output, "lineage-test", "transaction-test"));
            assertTrue(failure.getMessage().contains("outside the source world"), failure::getMessage);
            assertArrayEquals(level, Files.readAllBytes(levelFile));
            assertArrayEquals(chunk, Files.readAllBytes(regionFile));
            assertFalse(Files.exists(newManifest));
        }
    }

    @Test void aliasesCannotBypassTheSourceWorldBoundary() throws Exception {
        Path world = temp.resolve("saves/world");
        Path region = Files.createDirectories(world.resolve("region"));
        byte[] level = {1, 2, 3}; byte[] chunk = {4, 5, 6};
        Path levelFile = Files.write(world.resolve("level.dat"), level);
        Path regionFile = Files.write(region.resolve("r.0.0.mca"), chunk);
        Path aliasWorld = FixtureLinks.create(temp.resolve("save-alias"), world.getParent()).resolve("world");
        for (Path output : List.of(aliasWorld.resolve("level.dat"), aliasWorld.resolve("region/r.0.0.mca"))) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> PrestigeArchiveVerifier.generateManifest(world, output, "lineage-test", "transaction-test"));
            assertTrue(failure.getMessage().contains("outside the source world"), failure::getMessage);
        }
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> PrestigeArchiveVerifier.generateManifest(aliasWorld, regionFile, "lineage-test", "transaction-test"));
        assertTrue(failure.getMessage().contains("outside the source world"), failure::getMessage);
        assertArrayEquals(chunk, Files.readAllBytes(regionFile));

        Path sibling = Files.createDirectory(world.resolveSibling("world-backup"));
        Path manifest = sibling.resolve("manifest.tsv");
        PrestigeArchiveVerifier.generateManifest(aliasWorld, manifest, "lineage-test", "transaction-test");
        assertDoesNotThrow(() -> PrestigeArchiveVerifier.validateManifest(Files.readAllBytes(manifest)));
        assertArrayEquals(level, Files.readAllBytes(levelFile));
        assertArrayEquals(chunk, Files.readAllBytes(regionFile));
        try (var entries = Files.list(region)) {
            assertEquals(List.of(regionFile), entries.toList(), "No manifest or staging file may enter the save");
        }
    }

    @Test void generatorRejectsInventoriesOverTheByteBudgetWithoutReplacingPriorOutput() throws Exception {
        Path world = Files.createDirectory(temp.resolve("source"));
        Files.writeString(world.resolve("level.dat"), "level");
        Files.writeString(world.resolve("名.dat"), "data");
        Path manifest = temp.resolve("manifest.tsv");
        PrestigeArchiveVerifier.generateManifest(world, manifest, "lineage-test", "transaction-test");
        byte[] prior = Files.readAllBytes(manifest);
        assertDoesNotThrow(() -> PrestigeArchiveVerifier.generateManifest(world, manifest, "lineage-test", "transaction-test", prior.length));
        assertDoesNotThrow(() -> PrestigeArchiveVerifier.validateManifest(Files.readAllBytes(manifest)));
        assertThrows(IllegalArgumentException.class, () ->
                PrestigeArchiveVerifier.generateManifest(world, manifest, "lineage-test", "transaction-test", prior.length - 1));
        assertArrayEquals(prior, Files.readAllBytes(manifest));
    }

    @Test void manifestRejectsNulAndAFileThatIsAlsoAParentEvenWithAnInterveningSibling() {
        assertDoesNotThrow(() -> PrestigeArchiveVerifier.validateManifest(manifestOf("a.dat", "a/child", "level.dat")));
        var collision = assertThrows(IllegalArgumentException.class,
                () -> PrestigeArchiveVerifier.validateManifest(manifestOf("a", "a.dat", "a/child", "level.dat")));
        assertTrue(collision.getMessage().contains("both a file and a parent"));
        assertThrows(IllegalArgumentException.class, () -> PrestigeArchiveVerifier.validateManifest(manifestOf("bad\u0000name", "level.dat")));
    }

    private static byte[] manifestOf(String... paths) {
        StringBuilder manifest = new StringBuilder("BC_PRESTIGE_ARCHIVE_V1\nlineage\tlineage-test\ntransaction\ttransaction-test\nfile_count\t")
                .append(paths.length).append('\n');
        for (String path : paths) {
            manifest.append("file\t").append(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(path.getBytes(StandardCharsets.UTF_8)))
                    .append("\t0\t").append("0".repeat(64)).append('\n');
        }
        return manifest.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test void verificationRequiresTheExactZipInventoryBeforeFileContents() throws Exception {
        byte[] bytes = "content".getBytes(StandardCharsets.UTF_8);
        Path world = Files.createDirectory(temp.resolve("exact-world"));
        Files.write(world.resolve("level.dat"), bytes);
        Path manifestPath = temp.resolve("exact.tsv");
        PrestigeArchiveVerifier.generateManifest(world, manifestPath, "lineage-test", "transaction-test");
        byte[] manifest = Files.readAllBytes(manifestPath);
        for (var members : List.of(List.of("world/level.dat", "world/extra.dat"), List.of("world/LEVEL.dat"), List.of("world/level.dat/"))) {
            Path zip = temp.resolve("bad-" + members.hashCode() + ".zip");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
                out.putNextEntry(new ZipEntry(PrestigeArchiveVerifier.MANIFEST_NAME)); out.write(manifest); out.closeEntry();
                for (String name : members) {
                    out.putNextEntry(new ZipEntry(name)); out.write(bytes); out.closeEntry();
                }
            }
            assertThrows(IllegalArgumentException.class, () -> PrestigeArchiveVerifier.verify(zip, manifestPath, "lineage-test", "transaction-test"));
        }
    }

    @Test void generatorRejectsSymbolicLinks() throws Exception {
        Path world = temp.resolve("linked-world");
        Files.createDirectories(world);
        Files.writeString(world.resolve("level.dat"), "level", StandardCharsets.UTF_8);
        FixtureLinks.create(world.resolve("linked.dat"), world.resolve("level.dat"));

        assertThrows(IllegalArgumentException.class, () -> PrestigeArchiveVerifier.generateManifest(
                world, temp.resolve("linked.tsv"), "lineage-test", "transaction-test"));
    }
}
