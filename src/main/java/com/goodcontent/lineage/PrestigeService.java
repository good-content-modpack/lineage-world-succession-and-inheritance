package com.goodcontent.lineage;

import com.goodcontent.lineage.api.event.SchematicPublishedEvent;
import com.goodcontent.lineage.worldshaping.AxiomContracts;
import com.goodcontent.lineage.worldshaping.WorldAxiomService;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraftforge.common.MinecraftForge;

public final class PrestigeService {
    /** Expected rejection of an authored action, distinct from a failed state read. */
    public static final class Rejected extends IllegalStateException {
        public Rejected(String message) { super(message); }
    }

    /** Expected rejection of authored input, distinct from malformed durable state. */
    public static final class RejectedArgument extends IllegalArgumentException {
        public RejectedArgument(String message) { super(message); }
        RejectedArgument(IllegalArgumentException cause) { super(cause.getMessage(), cause); }
    }

    static void validateUserArgument(Runnable validation) {
        try { validation.run(); }
        catch (IllegalArgumentException rejection) { throw new RejectedArgument(rejection); }
    }

    static boolean reportOperationalFailure(Exception error, String message,
                                            java.util.function.BiConsumer<String, Throwable> warning) {
        if (error instanceof Rejected || error instanceof RejectedArgument) return false;
        warning.accept(message, error);
        return true;
    }

    public enum Recovery { NONE, DISCARD_DRAFT, DISCARD_STAGED }
    public record RecoveryDiagnostic(Recovery action, String message) {}
    record RecoveryOffer(Recovery action, String token) {}
    record Selection(PrestigePerks.Build build, List<String> biomes, String author) {
        Selection { biomes = List.copyOf(biomes); }
    }
    public record View(String status, String worldName, PrestigeContracts.Lineage lineage, List<String> selectedBiomes,
                       String author, List<String> allowedBiomes,
                       List<SchematicLibrary.Entry> published, boolean operator, PrestigePerks.Build perkBuild) {}

    private PrestigeService() {}

    /** True only where the external supervisor can complete a Prestige transaction. */
    public static boolean supportsPrestigeReset(MinecraftServer server) {
        return server.isDedicatedServer();
    }

    static void requirePrestigeReset(MinecraftServer server) {
        if (!supportsPrestigeReset(server)) {
            throw new Rejected("Prestige is disabled in single-player; use a supervised dedicated server");
        }
    }

    public static Path state(MinecraftServer server) {
        return server.getServerDirectory().toPath().toAbsolutePath().normalize().resolve(".lineage");
    }

    public static Path control(MinecraftServer server) { return state(server).resolve("control"); }
    public static Path lineagePath(MinecraftServer server) throws IOException {
        return lineageContext(server).stateRoot().resolve("lineage-v5.tsv");
    }

    public static PrestigeContracts.Lineage lineage(MinecraftServer server) throws IOException {
        return lineageContext(server).lineage();
    }

    public static Path lineagePlayerState(MinecraftServer server) throws IOException {
        return lineageContext(server).stateRoot();
    }

    private static SingleplayerLineageStore.Context lineageContext(MinecraftServer server) throws IOException {
        if (!supportsPrestigeReset(server)) {
            return SingleplayerLineageStore.open(state(server), server.getWorldPath(LevelResource.ROOT));
        }
        if (Files.exists(server.getServerDirectory().toPath().toAbsolutePath().normalize().resolve(".prestige"))) {
            throw new IllegalStateException("legacy .prestige state is unsupported; move or remove it before starting");
        }
        Path v5 = state(server).resolve("lineage-v5.tsv");
        if (!Files.isRegularFile(v5)) {
            if (Files.exists(state(server).resolve("lineage-v1.tsv")) || Files.exists(state(server).resolve("lineage-v2.tsv"))
                    || Files.exists(state(server).resolve("lineage-v3.tsv")) || Files.exists(state(server).resolve("lineage-v4.tsv"))) {
                throw new IllegalStateException("Prestige v1-v4 state is unsupported; archive or move .lineage and start a new lineage");
            }
            throw new IllegalStateException("prestige v5 wrapper has not initialized lineage state");
        }
        for (String legacy : List.of("draft-v4.tsv", "staged-request-v4.tsv", "reset-request-v4.tsv",
                "successor-request-v4.tsv", "health-result-v4.tsv", "shutdown-request-v4.tsv")) {
            if (Files.exists(control(server).resolve(legacy))) throw new IllegalStateException(
                    "Prestige v4 lifecycle state is unsupported; archive or move .lineage and start a new lineage");
        }
        for (String legacy : List.of("perks-v1.tsv", "control/perk-draft-v1.tsv", "control/staged-perks-v1.tsv",
                "control/reset-perks-v1.tsv", "control/perk-health-v2.tsv")) {
            if (Files.exists(state(server).resolve(legacy))) throw new IllegalStateException(
                    "Prestige perk v1 state is unsupported; archive or move .lineage and start a new lineage");
        }
        if (Files.exists(server.getWorldPath(LevelResource.ROOT).resolve("data/lineage/reset-binding-v4.tsv"))) {
            throw new IllegalStateException("Prestige v4 world binding is unsupported; archive the old world and start a new lineage");
        }
        PrestigeContracts.Lineage lineage = PrestigeContracts.readLineage(v5);
        return new SingleplayerLineageStore.Context(state(server), lineage);
    }

    public static List<String> allowedBiomes(MinecraftServer server) throws IOException {
        requirePrestigeReset(server);
        return allowedBiomes(server, PrestigePerks.draft(server));
    }

    public static List<String> allowedBiomes(MinecraftServer server, PrestigePerks.Build build) throws IOException {
        requirePrestigeReset(server);
        List<String> values = PrestigePerks.allowedBiomes(server, build);
        if (values.isEmpty()) throw new IllegalStateException("prestige biome allowlist is empty");
        for (String value : values) {
            PrestigeContracts.validateBiome(value);
            ResourceLocation id = new ResourceLocation(value);
            if (!server.registryAccess().registryOrThrow(Registries.BIOME).containsKey(id)) {
                throw new IllegalStateException("allowlisted biome is not registered: " + value);
            }
        }
        return values;
    }

    public static View view(ServerPlayer player, boolean includeSchematics) throws IOException {
        MinecraftServer server = player.server;
        requirePrestigeReset(server);
        PrestigeContracts.Lineage lineage = lineage(server);
        String currentWorld = worldName(server);
        RecoveryDiagnostic recovery = diagnoseRecovery(server, lineage, currentWorld);
        if (recovery.action() != Recovery.NONE) throw new IllegalStateException(recovery.message());
        String status = lifecycleStatus(server);
        Selection selection = switch (status) {
            case "staged" -> stagedSelection(server, lineage, currentWorld);
            case "committed", "successor-starting" -> resetSelection(server, lineage, currentWorld,
                    player.getGameProfile().getName());
            default -> draftSelection(server, lineage, currentWorld, player.getGameProfile().getName());
        };
        List<String> allowedBiomes = allowedBiomes(server, selection.build());
        boolean operator = player.hasPermissions(4);
        List<SchematicLibrary.Entry> published = List.of();
        if (includeSchematics) published = SchematicLibrary.list(server);
        return new View(status, currentWorld, lineage, selection.biomes(), selection.author(), allowedBiomes,
                published, operator, selection.build());
    }

    private static String lifecycleStatus(MinecraftServer server) {
        return Files.exists(control(server).resolve("successor-request-v5.tsv")) ? "successor-starting"
                : Files.exists(control(server).resolve("reset-request-v5.tsv")) ? "committed"
                : Files.exists(control(server).resolve("staged-request-v5.tsv")) ? "staged" : "draft";
    }

    private static Selection draftSelection(MinecraftServer server, PrestigeContracts.Lineage lineage,
                                            String currentWorld, String defaultAuthor) throws IOException {
        PrestigePerks.Build build = PrestigePerks.draft(server);
        com.goodcontent.lineage.worldshaping.WorldAxiomService.draft(server);
        Path path = control(server).resolve("draft-v5.tsv");
        if (!PrestigeContracts.regularFileOrAbsent(path)) {
            if (!build.biomes().isEmpty()) throw new IllegalStateException("prestige draft contracts are incomplete");
            return new Selection(build, build.biomes(), defaultAuthor);
        }
        PrestigeContracts.Draft draft = PrestigeContracts.readDraft(path);
        validateDraftSelection(lineage, currentWorld, draft, build);
        return new Selection(build, draft.biomes(), draft.author());
    }

    private static Selection stagedSelection(MinecraftServer server, PrestigeContracts.Lineage lineage,
                                             String currentWorld) throws IOException {
        Path path = control(server).resolve("staged-request-v5.tsv");
        if (!PrestigeContracts.regularFileOrAbsent(path) || !PrestigeContracts.regularFileOrAbsent(PrestigePerks.stagedPath(server))) {
            throw new IllegalStateException("staged prestige contracts are incomplete");
        }
        PrestigeContracts.Staged staged = PrestigeContracts.readStaged(path);
        PrestigePerks.Build build = PrestigePerks.staged(server);
        validateStagedSelection(lineage, currentWorld, staged, build);
        var axioms = com.goodcontent.lineage.worldshaping.AxiomContracts.read(
                com.goodcontent.lineage.worldshaping.WorldAxiomService.control(server,
                        com.goodcontent.lineage.worldshaping.WorldAxiomService.STAGED));
        com.goodcontent.lineage.worldshaping.AxiomContracts.identity(axioms, lineage.lineageId(), lineage.generation(), currentWorld);
        if (!axioms.phase().equals("staged")) throw new IllegalStateException("world-law staged phase mismatch");
        return new Selection(build, staged.biomes(), staged.author());
    }

    private static Selection resetSelection(MinecraftServer server, PrestigeContracts.Lineage lineage,
                                            String currentWorld, String defaultAuthor) throws IOException {
        Path path = control(server).resolve("reset-request-v5.tsv");
        if (!Files.isRegularFile(path) || !Files.isRegularFile(PrestigePerks.resetPath(server))) {
            throw new IllegalStateException("committed prestige contracts are incomplete");
        }
        PrestigeContracts.Reset reset = PrestigeContracts.readReset(path);
        PrestigePerks.Build build = PrestigePerks.reset(server, reset);
        if (!reset.lineageId().equals(lineage.lineageId())
                || (reset.baseGeneration() != lineage.generation()
                    && (reset.baseGeneration() == Long.MAX_VALUE || reset.baseGeneration() + 1 != lineage.generation()))
                || !reset.worldName().equals(currentWorld)) {
            throw new IllegalStateException("committed prestige identity is stale");
        }
        return new Selection(build, reset.biomes(), defaultAuthor);
    }

    static void validateDraftSelection(PrestigeContracts.Lineage lineage, String currentWorld,
                                       PrestigeContracts.Draft draft, PrestigePerks.Build build) {
        if (!draft.lineageId().equals(lineage.lineageId()) || draft.generation() != lineage.generation()
                || !draft.worldName().equals(currentWorld) || !build.lineageId().equals(lineage.lineageId())
                || build.baseGeneration() != lineage.generation()) {
            throw new IllegalStateException("draft identity is stale");
        }
        if (!draft.biomes().equals(build.biomes())) throw new IllegalStateException("draft biome snapshots do not match");
    }

    static void validateStagedSelection(PrestigeContracts.Lineage lineage, String currentWorld,
                                        PrestigeContracts.Staged staged, PrestigePerks.Build build) {
        if (!staged.lineageId().equals(lineage.lineageId()) || staged.generation() != lineage.generation()
                || !staged.worldName().equals(currentWorld) || !build.lineageId().equals(lineage.lineageId())
                || build.baseGeneration() != lineage.generation()) {
            throw new IllegalStateException("staged identity is stale");
        }
        if (!staged.biomes().equals(build.biomes())) throw new IllegalStateException("staged biome snapshots do not match");
    }

    public static RecoveryDiagnostic diagnoseRecovery(MinecraftServer server) {
        if (!supportsPrestigeReset(server)) return new RecoveryDiagnostic(Recovery.NONE, "");
        try {
            return diagnoseRecovery(server, lineage(server), worldName(server));
        } catch (Exception error) {
            return new RecoveryDiagnostic(Recovery.NONE, "Prestige state is unavailable; no in-game discard is authorized");
        }
    }

    private static RecoveryDiagnostic diagnoseRecovery(MinecraftServer server, PrestigeContracts.Lineage lineage,
                                                       String currentWorld) throws IOException {
        Path control = control(server);
        if (committedMarkerPresent(control)) return new RecoveryDiagnostic(Recovery.NONE, "");
        var intent = PrestigeCommitIntent.read(PrestigeCommitIntent.path(control, lineage), lineage,
                currentWorld, server.overworld().getSeed());
        if (intent != null && intent.cancelling()) {
            return new RecoveryDiagnostic(Recovery.DISCARD_STAGED, "Interrupted prestige cancellation; retry cancellation to finish it");
        }
        boolean stagedArtifacts = intent != null || anyRecoveryArtifact(control.resolve("staged-request-v5.tsv"),
                PrestigePerks.stagedPath(server), com.goodcontent.lineage.worldshaping.WorldAxiomService.control(server,
                        com.goodcontent.lineage.worldshaping.WorldAxiomService.STAGED));
        if (stagedArtifacts) {
            return checkRecoverableSelection(Recovery.DISCARD_STAGED, "staged prestige state",
                    () -> stagedSelection(server, lineage, currentWorld));
        }
        boolean draftArtifacts = anyRecoveryArtifact(control.resolve("draft-v5.tsv"), PrestigePerks.draftPath(server),
                com.goodcontent.lineage.worldshaping.WorldAxiomService.control(server,
                        com.goodcontent.lineage.worldshaping.WorldAxiomService.DRAFT));
        if (draftArtifacts) {
            // Draft resolution may consult active perks. Never discard a draft because
            // its fallback authority is missing for a promoted world or unreadable.
            PrestigePerks.requireActiveAuthority(server, lineage);
            return checkRecoverableSelection(Recovery.DISCARD_DRAFT, "prestige draft state",
                    () -> draftSelection(server, lineage, currentWorld, "Operator"));
        }
        return new RecoveryDiagnostic(Recovery.NONE, "");
    }

    public static boolean committedMarkerPresent(Path control) throws IOException {
        return PrestigeContracts.regularFileOrAbsent(control.resolve("reset-request-v5.tsv"))
                || PrestigeContracts.regularFileOrAbsent(control.resolve("successor-request-v5.tsv"));
    }

    public static void requireUncommitted(Path control) throws IOException {
        if (committedMarkerPresent(control)) throw new Rejected("a committed or active successor transaction owns this control state");
    }

    static boolean anyRecoveryArtifact(Path... paths) throws IOException {
        boolean any = false;
        for (Path path : paths) any |= PrestigeContracts.regularFileOrAbsent(path);
        return any;
    }

    @FunctionalInterface
    interface RecoverySelection { void validate() throws IOException; }

    static RecoveryDiagnostic checkRecoverableSelection(Recovery action, String label, RecoverySelection validate) throws IOException {
        try {
            validate.validate();
            return new RecoveryDiagnostic(Recovery.NONE, "");
        } catch (PrestigeContracts.UnsupportedControlFormat error) {
            throw new IOException("Unsupported prestige state; preserving control records", error);
        } catch (IllegalArgumentException | IllegalStateException error) {
            return recoverable(action, label, error);
        }
    }

    private static RecoveryDiagnostic recoverable(Recovery action, String label, Exception error) {
        String detail = error.getMessage();
        if (detail == null || detail.isBlank()) detail = error.getClass().getSimpleName();
        return new RecoveryDiagnostic(action, label + " is invalid: " + detail
                + "; a nearby operator may discard this uncommitted state");
    }

    static RecoveryOffer recoveryOffer(MinecraftServer server) {
        if (!supportsPrestigeReset(server)) return new RecoveryOffer(Recovery.NONE, "");
        try {
            var lineage = lineage(server);
            String world = worldName(server);
            var recovery = diagnoseRecovery(server, lineage, world).action();
            if (recovery == Recovery.NONE) return new RecoveryOffer(recovery, "");
            var control = control(server);
            Path[] targets = recovery == Recovery.DISCARD_STAGED ? new Path[]{control.resolve("staged-request-v5.tsv"),
                    PrestigePerks.stagedPath(server), control.resolve(WorldAxiomService.STAGED), PrestigeCommitIntent.path(control, lineage)}
                    : new Path[]{control.resolve("draft-v5.tsv"), PrestigePerks.draftPath(server), control.resolve(WorldAxiomService.DRAFT)};
            String identity = lineage.lineageId() + "/" + lineage.generation() + "/" + world + "/" + recovery.name();
            return new RecoveryOffer(recovery, recoveryFingerprint(identity, targets));
        } catch (Exception error) { return new RecoveryOffer(Recovery.NONE, ""); }
    }

    static String recoveryFingerprint(String identity, Path... paths) throws IOException {
        final java.security.MessageDigest digest;
        try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        digest.update(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (Path path : paths) {
            boolean present = PrestigeContracts.regularFileOrAbsent(path);
            digest.update((byte) (present ? 1 : 0));
            if (!present) continue;
            byte[] content;
            try (var in = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                content = in.readNBytes(AxiomContracts.MAX_BYTES + 1);
            }
            if (content.length > AxiomContracts.MAX_BYTES) throw new IOException("Oversized recovery control: " + path.getFileName());
            digest.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(content.length).array());
            digest.update(content);
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    public static void recoverInvalid(ServerPlayer player, BlockPos interfacePos, String expected) throws IOException {
        requirePrestigeReset(player.server);
        requireOperator(player);
        requireCondenser(player, interfacePos);
        MinecraftServer server = player.server;
        RecoveryOffer recovery = recoveryOffer(server);
        if (recovery.action() == Recovery.NONE || recovery.token().isEmpty() || !recovery.token().equals(expected)) {
            throw new Rejected("invalid uncommitted prestige state changed; refresh and confirm again");
        }
        if (committedMarkerPresent(control(server))) {
            throw new IllegalStateException("committed prestige state cannot be discarded in-game");
        }
        if (recovery.action() == Recovery.DISCARD_STAGED) {
            cancel(server);
        } else if (recovery.action() == Recovery.DISCARD_DRAFT) {
            Files.deleteIfExists(control(server).resolve("draft-v5.tsv"));
            Files.deleteIfExists(PrestigePerks.draftPath(server));
            WorldAxiomService.retireDraft(server);
            PrestigeNetwork.invalidateState(server);
        }
    }

    public static void saveDraft(ServerPlayer player, List<String> biomes) throws IOException {
        requireOperator(player);
        saveDraft(player.server, biomes, player.getGameProfile().getName());
    }

    public static void saveDraft(MinecraftServer server, List<String> biomes, String author) throws IOException {
        requirePrestigeReset(server);
        Path control = control(server);
        requireUncommitted(control);
        if (PrestigeContracts.regularFileOrAbsent(control.resolve("staged-request-v5.tsv")) || hasCommitIntent(server)) {
            throw new Rejected("prestige selection is locked");
        }
        validateUserArgument(() -> PrestigeContracts.validateBiomes(biomes));
        if (!allowedBiomes(server, PrestigePerks.draft(server)).containsAll(biomes)) throw new RejectedArgument("biome preference is not allowlisted");
        validateUserArgument(() -> PrestigeContracts.validateAuthor(author));
        PrestigeContracts.Lineage lineage = lineage(server);
        PrestigePerks.setBiomes(server, biomes);
        PrestigeContracts.writeDraft(control(server).resolve("draft-v5.tsv"), new PrestigeContracts.Draft(
                lineage.lineageId(), lineage.generation(), biomes, author, worldName(server)));
        PrestigeNetwork.invalidateState(server);
        observed("prestige.draft", "written", "draft_published");
    }

    public static void setBiomeSlot(ServerPlayer player, int slot, String value) throws IOException {
        requireOperator(player);
        requirePrestigeReset(player.server);
        if (slot < 0 || slot > 2) throw new RejectedArgument("biome preference slot is outside 1..3");
        List<String> current = new java.util.ArrayList<>(PrestigePerks.draft(player.server).biomes());
        if (value.equals("clear")) {
            if (slot == 0) throw new RejectedArgument("primary biome cannot be cleared");
            while (current.size() > slot) current.remove(current.size() - 1);
        } else {
            validateUserArgument(() -> PrestigeContracts.validateBiome(value));
            if (slot > current.size()) throw new RejectedArgument("biome preferences must be contiguous");
            if (current.contains(value) && (slot >= current.size() || !current.get(slot).equals(value))) {
                throw new RejectedArgument("biome preferences must be unique");
            }
            if (slot == current.size()) current.add(value); else current.set(slot, value);
        }
        saveDraft(player.server, current, player.getGameProfile().getName());
    }

    public static void stage(ServerPlayer player, BlockPos interfacePos) throws IOException {
        requireOperator(player);
        requireCondenser(player, interfacePos);
        stage(player.server);
        if (player.serverLevel().getBlockEntity(interfacePos) instanceof WorldCondenserBlockEntity) {
            CondenserStageVisual.start(player.serverLevel(), interfacePos);
            player.level().playSound(null, interfacePos, net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,
                    net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 1.2f);
        }
    }

    public static void stage(MinecraftServer server) throws IOException {
        requirePrestigeReset(server);
        Path control = control(server);
        requireUncommitted(control);
        if (hasCommitIntent(server) || anyRecoveryArtifact(control.resolve("staged-request-v5.tsv"), PrestigePerks.stagedPath(server),
                control.resolve(WorldAxiomService.STAGED))) {
            throw new Rejected("cancel or recover the existing staged state before restaging");
        }
        var outputs = resetOutputs(server);
        if (anyRecoveryArtifact(outputs.get(0), outputs.get(1), outputs.get(2))) {
            throw new IOException("Unproven prior prestige outputs must be reviewed before restaging");
        }
        Path draftPath = control.resolve("draft-v5.tsv");
        if (!PrestigeContracts.regularFileOrAbsent(draftPath)) {
            throw new Rejected("no prestige draft exists; select biomes first with /lineage select <biomes>");
        }
        PrestigeContracts.Draft draft = PrestigeContracts.readDraft(draftPath);
        PrestigeContracts.Lineage lineage = lineage(server);
        PrestigePerks.Build perks = PrestigePerks.draft(server);
        validateDraftSelection(lineage, worldName(server), draft, perks);
        if (!allowedBiomes(server, perks).containsAll(draft.biomes())) throw new IllegalStateException("draft biome is no longer allowlisted");
        PrestigePerks.validateBuild(server, perks);
        com.goodcontent.lineage.worldshaping.WorldAxiomService.stage(server);
        PrestigePerks.writeStaged(server, perks);
        PrestigeContracts.writeStaged(control(server).resolve("staged-request-v5.tsv"), new PrestigeContracts.Staged(
                draft.lineageId(), draft.generation(), draft.biomes(), draft.author(), draft.worldName()));
        PrestigeNetwork.invalidateState(server);
        observed("prestige.stage", "written", "staged_request_published");
    }

    public static void cancel(ServerPlayer player) throws IOException {
        requireOperator(player);
        cancel(player.server);
    }

    public static void cancel(ServerPlayer player, BlockPos interfacePos) throws IOException {
        requireOperator(player);
        requireCondenser(player, interfacePos);
        cancel(player.server);
    }

    public static void cancel(MinecraftServer server) throws IOException {
        requirePrestigeReset(server);
        Path control = control(server);
        requireUncommitted(control);
        var lineage = lineage(server);
        Path intentPath = PrestigeCommitIntent.path(control, lineage);
        var intent = PrestigeCommitIntent.read(intentPath, lineage, worldName(server), server.overworld().getSeed());
        PrestigeCommitIntent.cancel(control, intentPath, intent, resetOutputs(server),
                List.of(control.resolve(WorldAxiomService.STAGED), PrestigePerks.stagedPath(server),
                        control.resolve("staged-request-v5.tsv")), PrestigeCommitIntent.NONE);
        PrestigeNetwork.invalidateState(server);
        CondenserStageVisual.clear(server);
        observed("prestige.stage", "cancelled", "uncommitted_request");
    }

    public static boolean hasCommitIntent(MinecraftServer server) throws IOException {
        return PrestigeContracts.regularFileOrAbsent(PrestigeCommitIntent.path(control(server), lineage(server)));
    }

    private static List<Path> resetOutputs(MinecraftServer server) {
        Path control = control(server);
        return List.of(control.resolve(WorldAxiomService.RESET), PrestigePerks.resetPath(server), worldBindingPath(server),
                control.resolve("reset-request-v5.tsv"));
    }

    static void cancelStagedFiles(Path control, Path... staged) throws IOException {
        requireUncommitted(control);
        anyRecoveryArtifact(staged); // Validate every target before unlinking any.
        for (Path path : staged) Files.deleteIfExists(path);
    }

    public static String commit(ServerPlayer player, BlockPos interfacePos) throws IOException {
        requireOperator(player);
        requireCondenser(player, interfacePos);
        return commit(player.server);
    }

    public static String commit(MinecraftServer server) throws IOException {
        requirePrestigeReset(server);
        String currentWorld = worldName(server);
        Path control = control(server);
        Path resetPath = control.resolve("reset-request-v5.tsv");
        if (PrestigeContracts.regularFileOrAbsent(control.resolve("successor-request-v5.tsv"))) {
            throw new Rejected("the successor transaction already owns this control state");
        }
        if (PrestigeContracts.regularFileOrAbsent(resetPath)) return confirmInstalledReset(server, resetPath);
        PrestigeContracts.Lineage lineage = lineage(server);
        validateUserArgument(() -> PrestigeContracts.requireResetBase(lineage.generation()));
        long oldSeed = server.overworld().getSeed();
        Path intentPath = PrestigeCommitIntent.path(control, lineage);
        var intent = PrestigeCommitIntent.read(intentPath, lineage, currentWorld, oldSeed);
        if (intent != null && intent.cancelling()) throw new Rejected("Interrupted prestige cancellation; run /lineage cancel again");
        Path stagedPath = control.resolve("staged-request-v5.tsv");
        if (!PrestigeContracts.regularFileOrAbsent(stagedPath)) {
            throw new Rejected("no staged prestige request exists; run /lineage stage first");
        }
        PrestigeContracts.Staged staged = PrestigeContracts.readStaged(stagedPath);
        if (!staged.lineageId().equals(lineage.lineageId()) || staged.generation() != lineage.generation()
                || !staged.worldName().equals(currentWorld)) {
            throw new IllegalStateException("staged identity is stale");
        }
        Path lawsPath = control.resolve(WorldAxiomService.RESET);
        Path bindingPath = worldBindingPath(server);
        var oldBinding = PrestigeContracts.regularFileOrAbsent(bindingPath) ? PrestigeContracts.readWorldBinding(bindingPath) : null;
        var oldLaws = PrestigeContracts.regularFileOrAbsent(lawsPath) ? AxiomContracts.read(lawsPath) : null;
        String oldPerkTransaction = PrestigePerks.installedResetTransaction(server);
        String prior = commonTransaction(oldBinding == null ? null : oldBinding.transactionId(),
                oldLaws == null ? null : oldLaws.transaction(), oldPerkTransaction);
        String transaction = intent != null ? intent.transaction() : prior == null ? PrestigeContracts.newTransactionId() : prior;
        commonTransaction(prior, transaction);
        var reset = new PrestigeContracts.Reset(lineage.lineageId(), lineage.generation(), transaction,
                staged.worldName(), oldSeed, staged.biomes());
        var binding = bindingFor(reset);
        var laws = WorldAxiomService.prepareCommit(server, transaction);
        var perks = PrestigePerks.prepareCommit(server, staged.biomes());
        // An interrupted attempt can resume with its original transaction, but none of its
        // already published outputs may be overwritten or reinterpreted as a different plan.
        if (oldBinding != null && !oldBinding.equals(binding)) throw new IOException("Prior world binding does not belong to this staged reset");
        if (oldLaws != null && !oldLaws.equals(laws)) throw new IOException("Prior world-law reset differs from this staged reset");
        if (oldPerkTransaction != null && !PrestigePerks.reset(server, reset).equals(perks)) throw new IOException("Prior perk reset differs from this staged reset");
        var bytes = resetBytes(reset, binding, laws, perks);
        var desired = PrestigeCommitIntent.of(reset, bytes);
        boolean legacyOrphan = intent == null && prior != null;
        PrestigeCommitIntent.publish(intentPath, intent, desired, legacyOrphan, resetOutputs(server), bytes,
                PrestigeCommitIntent.NONE);
        if (!legacyOrphan) retireCommitIntent(intentPath);
        return scheduleCommittedReset(server, reset);
    }

    private static String confirmInstalledReset(MinecraftServer server, Path resetPath) throws IOException {
        var reset = PrestigeContracts.readReset(resetPath);
        Path bindingPath = worldBindingPath(server);
        Path lawsPath = control(server).resolve(WorldAxiomService.RESET);
        var binding = PrestigeContracts.readWorldBinding(bindingPath);
        var laws = AxiomContracts.read(lawsPath);
        var lineage = lineage(server);
        String world = worldName(server);
        long seed = server.overworld().getSeed();
        validateInstalledSource(reset, binding, laws, lineage, world, seed);
        var perks = PrestigePerks.reset(server, reset);
        Path intentPath = PrestigeCommitIntent.path(control(server), lineage);
        var intent = PrestigeCommitIntent.read(intentPath, lineage, world, seed);
        if (intent != null && !intent.equals(PrestigeCommitIntent.of(reset, resetBytes(reset, binding, laws, perks)))) {
            throw new IOException("Installed reset does not match its durable commit intent");
        }
        PrestigeContracts.confirmWorldBinding(bindingPath, binding);
        DurableControlFile.confirm(lawsPath, AxiomContracts.encode(laws));
        PrestigePerks.confirmReset(server, perks, reset.transactionId());
        PrestigeContracts.confirmReset(resetPath, reset);
        if (intent != null) retireCommitIntent(intentPath);
        return scheduleCommittedReset(server, reset);
    }

    private static List<byte[]> resetBytes(PrestigeContracts.Reset reset, PrestigeContracts.WorldBinding binding,
                                           AxiomContracts.Build laws, PrestigePerks.Build perks) {
        return List.of(AxiomContracts.encode(laws), PrestigePerks.resetBytes(perks, reset.transactionId()),
                PrestigeContracts.worldBindingBytes(binding), PrestigeContracts.resetBytes(reset));
    }

    private static void retireCommitIntent(Path path) {
        try { DurableControlFile.delete(path); }
        catch (IOException error) { PrestigeMod.LOGGER.warn("Committed reset retained its intent {}", path, error); }
    }

    private static PrestigeContracts.WorldBinding bindingFor(PrestigeContracts.Reset reset) {
        return new PrestigeContracts.WorldBinding(reset.lineageId(), reset.baseGeneration(), reset.transactionId(),
                reset.worldName(), reset.oldSeed(), reset.biomes());
    }

    static String commonTransaction(String... ids) throws IOException {
        String expected = null;
        for (String id : ids) {
            if (id == null) continue;
            PrestigeContracts.validateId("transaction ID", id);
            if (expected != null && !expected.equals(id)) throw new IOException("Interrupted reset records belong to different transactions; leaving all files intact");
            expected = id;
        }
        return expected;
    }

    static void validateInstalledSource(PrestigeContracts.Reset reset, PrestigeContracts.WorldBinding binding,
                                        AxiomContracts.Build laws, PrestigeContracts.Lineage lineage,
                                        String world, long seed) throws IOException {
        if (!reset.lineageId().equals(lineage.lineageId()) || reset.baseGeneration() != lineage.generation()
                || !reset.worldName().equals(world) || reset.oldSeed() != seed || !bindingFor(reset).equals(binding)
                || !laws.phase().equals("committed") || !laws.lineage().equals(reset.lineageId())
                || laws.baseGeneration() != reset.baseGeneration() || !laws.sourceWorld().equals(world)
                || !laws.transaction().equals(reset.transactionId())) {
            throw new IOException("Installed reset does not exactly bind this current source save");
        }
    }

    private static String scheduleCommittedReset(MinecraftServer server, PrestigeContracts.Reset reset) {
        String transaction = reset.transactionId();
        if (PlaytestDiagnostics.LOG.enabled("prestige")) PlaytestDiagnostics.LOG.event("prestige", "prestige.commit", "server",
                "reset_request_written", "awaiting_normal_halt", () -> com.goodcontent.lineage.diagnostics.PlaytestLog.fields(
                    "transaction", transaction, "generation", reset.baseGeneration()));
        // Only a fully bound, durable reset marker may request Minecraft's normal save/stop.
        PrestigeCoordinator.scheduleStop();
        retireCommittedControls(control(server), (path, failure) ->
                PrestigeMod.LOGGER.warn("Committed reset retained retired control {}", path, failure));
        PrestigeNetwork.invalidateState(server);
        CondenserStageVisual.clear(server);
        return transaction;
    }

    static void retireCommittedControls(Path control, java.util.function.BiConsumer<Path, IOException> warning) {
        for (String name : List.of("staged-request-v5.tsv", "draft-v5.tsv")) {
            Path path = control.resolve(name);
            try {
                if (PrestigeContracts.regularFileOrAbsent(path)) Files.deleteIfExists(path);
            } catch (IOException failure) { warning.accept(path, failure); }
        }
    }

    private static void observed(String event, String result, String reason) {
        if (PlaytestDiagnostics.LOG.enabled("prestige")) PlaytestDiagnostics.LOG.event("prestige", event, "server", result, reason, null);
    }

    public static SchematicLibrary.Entry publish(ServerPlayer player, String fileName, byte[] compressedNbt) throws IOException {
        requirePrestigeReset(player.server);
        requireOperator(player);
        String author = player.getGameProfile().getName();
        long generation = lineage(player.server).generation();
        SchematicLibrary.Entry entry = SchematicLibrary.publish(player.server, author, fileName, compressedNbt, generation);
        PrestigeNetwork.invalidateState(player.server);
        String episodeId=java.util.UUID.nameUUIDFromBytes((author+"\u0000"+fileName).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        MinecraftForge.EVENT_BUS.post(new SchematicPublishedEvent(player, entry.id(), entry.sha256(),
                entry.originalName(), entry.generation(), episodeId));
        return entry;
    }

    public static void remove(ServerPlayer player, String id) throws IOException {
        requirePrestigeReset(player.server);
        requireOperator(player);
        SchematicLibrary.remove(player.server, id);
        PrestigeNetwork.invalidateState(player.server);
    }

    private static void requireCondenser(ServerPlayer player, BlockPos pos) {
        if (!(player.level().getBlockEntity(pos) instanceof WorldCondenserBlockEntity)
                || !WorldCondenserAssembly.valid(player.level(), pos)) {
            throw new Rejected("a nearby Condenser above an unbound Font is required");
        }
    }

    static void requireOperator(ServerPlayer player) {
        requireOperator(player.hasPermissions(4));
    }

    static void requireOperator(boolean operator) {
        if (!operator) throw new RejectedArgument("permission level 4 required");
    }

    public static String worldName(MinecraftServer server) {
        Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        String name = root.getFileName().toString();
        PrestigeContracts.validateWorldName(name);
        return name;
    }

    public static Path worldBindingPath(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                .resolve("data/lineage/reset-binding-v5.tsv");
    }
}
