package com.goodcontent.lineage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Durable profile-level lineage storage bound to one independently-created single-player save. */
final class SingleplayerLineageStore {
    private static final String BINDING_FILE = "singleplayer-lineage-v1.tsv";
    static final String PREPARATION_FILE = "singleplayer-lineage-prepare-v1.tsv";

    record Context(Path stateRoot, PrestigeContracts.Lineage lineage) {}

    private SingleplayerLineageStore() {}

    static synchronized Context open(Path globalStateRoot, Path worldRoot) throws IOException {
        Path normalizedGlobal = globalStateRoot.toAbsolutePath().normalize();
        Path normalizedWorld = worldRoot.toAbsolutePath().normalize();
        ensureSafeDirectory(normalizedGlobal);
        ensureSafeDirectory(normalizedGlobal.resolve("singleplayer"));
        ensureSafeDirectory(normalizedGlobal.resolve("singleplayer/lineages"));
        Path worldData = normalizedWorld.resolve("data");
        ensureSafeDirectory(worldData);
        Path bindingRoot = worldData.resolve("lineage");
        ensureSafeDirectory(bindingRoot);
        Path bindingPath = bindingRoot.resolve(BINDING_FILE);
        Path preparation = bindingRoot.resolve(PREPARATION_FILE);
        if (PrestigeContracts.regularFileOrAbsent(bindingPath)) {
            var binding = PrestigeContracts.readSingleplayerBinding(bindingPath);
            if (PrestigeContracts.regularFileOrAbsent(preparation)) {
                var prepared = readPreparation(preparation);
                if (!prepared.equals(binding)) throw new IOException("Single-player lineage preparation conflicts with final binding");
                PrestigeContracts.confirmSingleplayerBinding(bindingPath, binding);
            }
            return loadBound(normalizedGlobal, binding);
        }

        // Make the save-local ownership decision durable BEFORE allocating global lineage state.
        forceDirectory(worldData);
        forceDirectory(normalizedWorld);
        PrestigeContracts.SingleplayerBinding binding;
        if (PrestigeContracts.regularFileOrAbsent(preparation)) {
            binding = readPreparation(preparation);
        } else {
            binding = legacyPreparation(normalizedGlobal, bindingRoot);
            if (binding == null) binding = new PrestigeContracts.SingleplayerBinding(PrestigeContracts.newLineageId(), 0);
            PrestigeContracts.writeSingleplayerBinding(preparation, binding);
        }
        Path stateRoot = lineageStateRoot(normalizedGlobal, binding.lineageId());
        ensureSafeDirectory(stateRoot);
        Path lineagePath = stateRoot.resolve("lineage-v5.tsv");
        var initial = new PrestigeContracts.Lineage(binding.lineageId(), 0, 0);
        if (!PrestigeContracts.regularFileOrAbsent(lineagePath)) {
            try (var entries = Files.list(stateRoot)) {
                if (entries.anyMatch(entry -> !isInitialLineageTemporary(entry))) {
                    throw new IOException("Prepared lineage directory contains unbound data; leaving all files intact");
                }
            }
            PrestigeContracts.writeInitialSingleplayerLineage(lineagePath, initial);
        }
        var context = loadBound(normalizedGlobal, binding);
        PrestigeContracts.confirmSingleplayerLineage(lineagePath, context.lineage());
        forceDirectory(stateRoot.getParent());
        forceDirectory(stateRoot.getParent().getParent());
        forceDirectory(normalizedGlobal);
        PrestigeContracts.writeSingleplayerBinding(bindingPath, binding);
        return context;
    }

    private static PrestigeContracts.SingleplayerBinding readPreparation(Path path) throws IOException {
        var binding = PrestigeContracts.readSingleplayerBinding(path);
        if (binding.generation() != 0) throw new IOException("Single-player lineage creation must start at generation zero");
        PrestigeContracts.confirmSingleplayerBinding(path, binding);
        return binding;
    }

    private static PrestigeContracts.SingleplayerBinding legacyPreparation(Path global, Path bindingRoot) throws IOException {
        Path fixedPartial = bindingRoot.resolve(BINDING_FILE + ".partial");
        // Previous releases wrote this exact partial only after installing the lineage state.
        // Never guess from arbitrary or multiple temp files, or erase one on uncertain ownership.
        try (var entries = Files.list(bindingRoot)) {
            if (entries.anyMatch(path -> {
                String name = path.getFileName().toString();
                return name.endsWith(".partial") && (name.startsWith(".singleplayer-lineage-") || name.startsWith("." + BINDING_FILE + "."))
                        && !name.startsWith("." + PREPARATION_FILE + ".");
            })) throw new IOException("Ambiguous interrupted single-player binding; preserve it for explicit recovery");
        }
        if (!PrestigeContracts.regularFileOrAbsent(fixedPartial)) return null;
        var binding = PrestigeContracts.readSingleplayerBinding(fixedPartial);
        if (binding.generation() != 0) throw new IOException("Legacy single-player partial is not a generation-zero preparation");
        loadBound(global, binding);
        return binding;
    }

    private static boolean isInitialLineageTemporary(Path entry) {
        String name = entry.getFileName().toString();
        return name.startsWith(".lineage-v5.tsv.") && name.endsWith(".partial") && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS);
    }

    private static void forceDirectory(Path path) throws IOException {
        try (FileChannel directory = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) { directory.force(true); }
        catch (UnsupportedOperationException error) { throw new IOException("Cannot force single-player lineage directory: " + path, error); }
    }

    private static Context loadBound(Path globalStateRoot, PrestigeContracts.SingleplayerBinding binding)
            throws IOException {
        Path stateRoot = lineageStateRoot(globalStateRoot, binding.lineageId());
        requireSafeDirectory(stateRoot);
        Path lineagePath = stateRoot.resolve("lineage-v5.tsv");
        requireRegularFile(lineagePath, "single-player lineage state");
        PrestigeContracts.Lineage lineage = PrestigeContracts.readLineage(lineagePath);
        if (!lineage.lineageId().equals(binding.lineageId()) || lineage.generation() != binding.generation()) {
            throw new IllegalStateException("single-player world binding does not match durable lineage state");
        }
        return new Context(stateRoot, lineage);
    }

    private static Path lineageStateRoot(Path globalStateRoot, String lineageId) {
        PrestigeContracts.validateId("lineage ID", lineageId);
        Path lineages = globalStateRoot.resolve("singleplayer/lineages").normalize();
        Path result = lineages.resolve(lineageId).normalize();
        if (!result.startsWith(lineages)) throw new IllegalArgumentException("single-player lineage path escaped state root");
        return result;
    }

    private static void ensureSafeDirectory(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
                throw new IOException("single-player lineage state root is unsafe");
            }
            return;
        }
        Files.createDirectories(path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            throw new IOException("single-player lineage state root is unsafe");
        }
    }

    private static void requireSafeDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            throw new IOException("single-player lineage state root is missing or unsafe");
        }
    }

    private static void requireRegularFile(Path path, String label) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            throw new IOException(label + " is not a regular file");
        }
    }
}
