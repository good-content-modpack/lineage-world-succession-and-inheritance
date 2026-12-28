package com.goodcontent.lineage;

import com.goodcontent.lineage.worldshaping.AxiomContracts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Durable ownership of exactly the outputs a fresh source-side prestige commit may create. */
record PrestigeCommitIntent(String lineage, long generation, String transaction, String world, long seed,
                            boolean cancelling, List<String> digests) {
    private static final String MAGIC = "lineage-prestige-commit-v1";
    private static final int COMPANIONS = 3;
    private static final int OUTPUTS = COMPANIONS + 1;

    @FunctionalInterface interface AfterOperation { void accept(Path path) throws IOException; }
    static final AfterOperation NONE = path -> {};

    PrestigeCommitIntent {
        PrestigeContracts.validateId("lineage ID", lineage);
        if (generation < 0) throw new IllegalArgumentException("Negative prestige generation");
        PrestigeContracts.validateId("transaction ID", transaction);
        PrestigeContracts.validateWorldName(world);
        digests = List.copyOf(digests);
        if (digests.size() != OUTPUTS || digests.stream().anyMatch(value -> !value.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("Invalid prestige commit output fingerprints");
        }
    }

    static Path path(Path control, PrestigeContracts.Lineage lineage) {
        PrestigeContracts.validateId("lineage ID", lineage.lineageId());
        return control.resolve("commit-intent-v1-" + lineage.lineageId() + "-" + lineage.generation() + ".tsv");
    }

    static PrestigeCommitIntent of(PrestigeContracts.Reset reset, List<byte[]> outputs) {
        return new PrestigeCommitIntent(reset.lineageId(), reset.baseGeneration(), reset.transactionId(), reset.worldName(),
                reset.oldSeed(), false, outputs.stream().map(PrestigeCommitIntent::digest).toList());
    }

    static PrestigeCommitIntent read(Path path, PrestigeContracts.Lineage lineage, String world, long seed) throws IOException {
        if (!PrestigeContracts.regularFileOrAbsent(path)) return null;
        try {
            byte[] bytes = readBounded(path, 1024);
            String[] fields = new String(bytes, StandardCharsets.UTF_8).split("\n", -1);
            if (fields.length != 12 || !fields[0].equals(MAGIC) || !fields[11].isEmpty()
                    || !(fields[6].equals("commit") || fields[6].equals("cancel"))) {
                throw new IOException("Unsupported or malformed prestige commit intent: " + path.getFileName());
            }
            PrestigeCommitIntent intent = new PrestigeCommitIntent(fields[1], Long.parseLong(fields[2]), fields[3], fields[4],
                    Long.parseLong(fields[5]), fields[6].equals("cancel"), List.of(fields[7], fields[8], fields[9], fields[10]));
            if (!intent.lineage.equals(lineage.lineageId()) || intent.generation != lineage.generation()
                    || !intent.world.equals(world) || intent.seed != seed) {
                throw new IOException("Prestige intent does not bind this source save");
            }
            DurableControlFile.confirm(path, intent.bytes());
            return intent;
        } catch (IllegalArgumentException error) {
            throw new IOException("Malformed prestige commit intent: " + path.getFileName(), error);
        }
    }

    private byte[] bytes() {
        return PrestigeContracts.contractBytes(List.of(MAGIC, lineage, Long.toString(generation), transaction, world,
                Long.toString(seed), cancelling ? "cancel" : "commit", digests.get(0), digests.get(1), digests.get(2), digests.get(3)));
    }

    /** Paths are the configured laws, perks, source binding and final reset marker, in that order. */
    static void publish(Path intentPath, PrestigeCommitIntent previous, PrestigeCommitIntent desired,
                        boolean legacyOrphan, List<Path> paths, List<byte[]> bytes, AfterOperation after) throws IOException {
        if (previous != null && previous.cancelling) throw new IOException("Interrupted prestige cancellation; run /lineage cancel again");
        if (previous != null && !previous.equals(desired)) throw new IOException("Staged reset differs from its durable intent; cancel before restaging");
        // Preflight all participants before installing anything. Legacy records can be resumed
        // only when their bytes match; never retroactively claim them as our deletable outputs.
        for (int i = 0; i < OUTPUTS; i++) {
            if (PrestigeContracts.regularFileOrAbsent(paths.get(i))) {
                if (previous == null && !legacyOrphan) throw new IOException("Unexpected prior prestige output: " + paths.get(i));
                DurableControlFile.confirm(paths.get(i), bytes.get(i));
            }
        }
        if (previous == null && !legacyOrphan) {
            PrestigeContracts.writeNewControl(intentPath, desired.bytes());
            after.accept(intentPath);
        }
        for (int i = 0; i < OUTPUTS; i++) {
            Path path = paths.get(i);
            if (PrestigeContracts.regularFileOrAbsent(path)) DurableControlFile.confirm(path, bytes.get(i));
            else PrestigeContracts.writeNewControl(path, bytes.get(i));
            after.accept(path);
        }
    }

    static void cancel(Path control, Path intentPath, PrestigeCommitIntent intent, List<Path> paths,
                       List<Path> staged, AfterOperation after) throws IOException {
        PrestigeService.requireUncommitted(control);
        if (intent == null) {
            if (PrestigeService.anyRecoveryArtifact(paths.subList(0, COMPANIONS).toArray(Path[]::new))) {
                throw new IOException("Unproven prior prestige outputs; retry the exact staged commit or have an operator review the files offline");
            }
            PrestigeService.cancelStagedFiles(control, staged.toArray(Path[]::new));
            return;
        }
        PrestigeService.anyRecoveryArtifact(staged.toArray(Path[]::new));
        for (int i = 0; i < COMPANIONS; i++) intent.verifyIfPresent(paths.get(i), i);
        if (!intent.cancelling) {
            DurableControlFile.confirm(intentPath, intent.bytes());
            DurableControlFile.replace(intentPath, new PrestigeCommitIntent(intent.lineage, intent.generation,
                    intent.transaction, intent.world, intent.seed, true, intent.digests).bytes());
            after.accept(intentPath);
        }
        for (int i = 0; i < COMPANIONS; i++) {
            Path path = paths.get(i);
            intent.verifyIfPresent(path, i);
            DurableControlFile.delete(path);
            after.accept(path);
        }
        for (Path path : staged) {
            DurableControlFile.delete(path);
            after.accept(path);
        }
        DurableControlFile.delete(intentPath);
    }

    private void verifyIfPresent(Path path, int index) throws IOException {
        if (PrestigeContracts.regularFileOrAbsent(path) && !digests.get(index).equals(digest(readBounded(path, AxiomContracts.MAX_BYTES)))) {
            throw new IOException("Unproven prior prestige output; preserving " + path);
        }
    }

    private static byte[] readBounded(Path path, int limit) throws IOException {
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Oversized prestige control: " + path.getFileName());
            return bytes;
        }
    }

    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
