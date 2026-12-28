package com.goodcontent.lineage;

import com.goodcontent.lineage.PrestigeMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

public final class PrestigeNetwork {
    private static final String VERSION = "9";
    private static final int REFRESH_CACHE_TICKS = 10;
    private static final int SYNC_ENTRIES_PER_TICK = 4;
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(PrestigeMod.MOD_ID, "lineage"))
            .networkProtocolVersion(() -> VERSION).clientAcceptedVersions(VERSION::equals)
            .serverAcceptedVersions(VERSION::equals).simpleChannel();
    private static int discriminator;
    private static final CondenserInteractionState<ServerPlayer, CachedState> STATE_CACHE = new CondenserInteractionState<>();
    static void invalidateState(net.minecraft.server.MinecraftServer server) {
        STATE_CACHE.invalidate(player -> player.server == server);
    }
    private static final Map<ServerPlayer, Long> LAST_PHYSICAL_OPEN = new WeakHashMap<>();
    private record SyncOffer(net.minecraft.server.MinecraftServer server, List<SchematicLibrary.Entry> entries) {}
    private static final Map<Connection, SyncOffer> SYNC_OFFERS = new WeakHashMap<>();
    private static final LinkedHashMap<Connection, SyncBatch> SYNC_QUEUES = new LinkedHashMap<>();

    private PrestigeNetwork() {}

    public static void register() {
        CHANNEL.messageBuilder(ActionPacket.class, discriminator++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ActionPacket::encode).decoder(ActionPacket::decode).consumerMainThread(ActionPacket::handle).add();
        CHANNEL.messageBuilder(PublishPacket.class, discriminator++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PublishPacket::encode).decoder(PublishPacket::decode).consumerMainThread(PublishPacket::handle).add();
        CHANNEL.messageBuilder(StatePacket.class, discriminator++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(StatePacket::encode).decoder(StatePacket::decode).consumerMainThread(StatePacket::handle).add();
        CHANNEL.messageBuilder(DownloadPacket.class, discriminator++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(DownloadPacket::encode).decoder(DownloadPacket::decode).consumerMainThread(DownloadPacket::handle).add();
        CHANNEL.messageBuilder(SyncManifestPacket.class, discriminator++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncManifestPacket::encode).decoder(SyncManifestPacket::decode).consumerMainThread(SyncManifestPacket::handle).add();
        CHANNEL.messageBuilder(SyncRequestPacket.class, discriminator++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(SyncRequestPacket::encode).decoder(SyncRequestPacket::decode).consumerMainThread(SyncRequestPacket::handle).add();
    }

    public static void sendAction(Action action, BlockPos pos, String value) {
        CHANNEL.sendToServer(new ActionPacket(action, pos, value));
    }
    public static void sendPublish(BlockPos pos, String name, byte[] compressedNbt) {
        CHANNEL.sendToServer(new PublishPacket(pos, name, compressedNbt));
    }
    static void requestAutomaticSync(long token, List<String> ids) { CHANNEL.sendToServer(new SyncRequestPacket(token, ids)); }
    static void requestDownload(long token, BlockPos pos, String id) { CHANNEL.sendToServer(new ActionPacket(Action.DOWNLOAD, pos, id, token)); }
    public static void sendManifest(ServerPlayer player) {
        if (!PrestigeService.supportsPrestigeReset(player.server)) return;
        try {
            var offered = SchematicLibrary.list(player.server);
            List<ClientEntry> entries = offered.stream().map(entry -> new ClientEntry(
                    entry.id(), entry.author(), entry.originalName(), entry.size(), entry.sha256())).toList();
            SYNC_OFFERS.put(player.connection.connection, new SyncOffer(player.server, offered));
            CHANNEL.sendTo(new SyncManifestPacket(entries), player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
        } catch (Exception error) { PrestigeMod.LOGGER.warn("Could not build schematic manifest", error); }
    }
    public static void cancelSync(ServerPlayer player) {
        if (player.connection == null) return;
        Connection connection = player.connection.connection;
        SYNC_OFFERS.remove(connection); SYNC_QUEUES.remove(connection);
    }
    static void cancelSync(net.minecraft.server.MinecraftServer server) {
        SYNC_OFFERS.values().removeIf(offer -> offer.server == server);
        SYNC_QUEUES.values().removeIf(batch -> batch.server == server);
    }
    public static void tickSync(net.minecraft.server.MinecraftServer server) {
        if (!PrestigeService.supportsPrestigeReset(server) || SYNC_QUEUES.isEmpty()) return;
        Map<String, byte[]> verified = new java.util.HashMap<>();
        SchematicSyncSlice.drain(SYNC_QUEUES, SYNC_ENTRIES_PER_TICK, (connection, batch) -> {
            if (batch.server != server) return true;
            ServerPlayer player = server.getPlayerList().getPlayer(batch.player);
            if (player == null || player.connection.connection != connection || !connection.isConnected()) return false;
            SchematicLibrary.Entry entry = batch.entries.removeFirst();
            byte[] data;
            try { data = SchematicLibrary.download(server, entry, verified); }
            catch (Exception error) {
                PrestigeMod.LOGGER.warn("Automatic schematic sync failed for {}", entry.id(), error);
                data = new byte[0];
            }
            try { sendDownload(player, entry, data, batch.token, true, ++batch.sent, batch.total); }
            catch (RuntimeException error) {
                PrestigeMod.LOGGER.warn("Schematic sync connection could not deliver {}", entry.id(), error);
                return false;
            }
            return !batch.entries.isEmpty();
        });
    }

    private static void sendDownload(ServerPlayer player, SchematicLibrary.Entry entry, byte[] data,
                                     long token, boolean automatic, int ordinal, int total) {
        CHANNEL.sendTo(new DownloadPacket(entry.author(), entry.originalName(), entry.sha256(), data, token,
                automatic, ordinal, total), player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
    }

    public static boolean allowPhysicalOpen(ServerPlayer player) {
        long now = player.server.overworld().getGameTime();
        return CondenserInteractionState.admit(LAST_PHYSICAL_OPEN, player, now, REFRESH_CACHE_TICKS);
    }

    public static void sendState(ServerPlayer player, ViewKind view, boolean allowCached) {
        if (!(player.containerMenu instanceof WorldCondenserMenu menu)) return;
        BlockPos pos = menu.pos();
        int menuId = menu.containerId;
        long now = player.server.overworld().getGameTime();
        CachedState cached = STATE_CACHE.get(player);
        if (allowCached && cached != null && cached.packet.error().isEmpty()
                && cached.packet.matches(menuId, pos, view) && cached.packet.operator() == player.hasPermissions(4)
                && now >= cached.tick && now - cached.tick < REFRESH_CACHE_TICKS) {
            send(player, cached.packet);
            return;
        }
        try {
            StatePacket packet = new StatePacket(PrestigeService.view(player, view == ViewKind.SCHEMATICS), pos, view, menuId);
            STATE_CACHE.put(player, new CachedState(now, packet));
            send(player, packet);
        } catch (Exception error) {
            String message = safeError(error);
            PrestigeMod.LOGGER.warn("World Condenser state operation failed", error);
            var offer = player.hasPermissions(4) ? PrestigeService.recoveryOffer(player.server)
                    : new PrestigeService.RecoveryOffer(PrestigeService.Recovery.NONE, "");
            StatePacket packet = StatePacket.failure(pos, view, menuId, message, player.hasPermissions(4), offer);
            STATE_CACHE.put(player, new CachedState(now, packet));
            send(player, packet);
        }
    }

    private static void send(ServerPlayer player, StatePacket packet) {
        CHANNEL.sendTo(packet, player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
    }

    private static String safeError(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) message = error.getClass().getSimpleName();
        return message.length() <= 256 ? message : message.substring(0, 255) + "…";
    }

    private record CachedState(long tick, StatePacket packet) {}
    public enum ViewKind { RESET, SCHEMATICS, PERKS }
    public enum Action { REFRESH_RESET, REFRESH_SCHEMATICS, REFRESH_PERKS, SET_BIOME_1, SET_BIOME_2, SET_BIOME_3,
        TOGGLE_PERK, STAGE, CANCEL, COMMIT, RECOVER_INVALID, DOWNLOAD, REMOVE }

    public record ActionPacket(Action action, BlockPos pos, String value, long downloadToken) {
        public ActionPacket(Action action, BlockPos pos, String value) { this(action, pos, value, 0); }
        static void encode(ActionPacket packet, FriendlyByteBuf buffer) {
            buffer.writeEnum(packet.action); buffer.writeBlockPos(packet.pos); buffer.writeUtf(packet.value, 256);
            if (packet.action == Action.DOWNLOAD) buffer.writeVarLong(packet.downloadToken);
        }
        static ActionPacket decode(FriendlyByteBuf buffer) {
            Action action = buffer.readEnum(Action.class);
            BlockPos pos = buffer.readBlockPos(); String value = buffer.readUtf(256);
            return new ActionPacket(action, pos, value, action == Action.DOWNLOAD ? buffer.readVarLong() : 0);
        }
        static void handle(ActionPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.setPacketHandled(true);
            ServerPlayer player = context.getSender();
            if (player == null || !(player.containerMenu instanceof WorldCondenserMenu menu) || !menu.pos().equals(packet.pos)) return;
            if (!PrestigeService.supportsPrestigeReset(player.server)) {
                player.displayClientMessage(Component.literal("Prestige is disabled in single-player."), false);
                return;
            }
            try {
                switch (packet.action) {
                    case REFRESH_RESET -> sendState(player, ViewKind.RESET, true);
                    case REFRESH_SCHEMATICS -> sendState(player, ViewKind.SCHEMATICS, true);
                    case REFRESH_PERKS -> sendState(player, ViewKind.PERKS, true);
                    case SET_BIOME_1 -> { requirePhysicalMenu(player, menu); PrestigeService.setBiomeSlot(player, 0, packet.value); }
                    case SET_BIOME_2 -> { requirePhysicalMenu(player, menu); PrestigeService.setBiomeSlot(player, 1, packet.value); }
                    case SET_BIOME_3 -> { requirePhysicalMenu(player, menu); PrestigeService.setBiomeSlot(player, 2, packet.value); }
                    case TOGGLE_PERK -> { requirePhysicalMenu(player, menu); PrestigePerks.toggle(player, packet.value); }
                    case STAGE -> {
                        requirePhysicalMenu(player, menu);
                        PrestigeService.stage(player, packet.pos);
                    }
                    case CANCEL -> { requirePhysicalMenu(player, menu); PrestigeService.cancel(player, packet.pos); }
                    case COMMIT -> {
                        requirePhysicalMenu(player, menu);
                        if (!packet.value.isEmpty()) throw new PrestigeService.RejectedArgument("commit does not accept a world name");
                        String tx = PrestigeService.commit(player, packet.pos);
                        player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.PORTAL,
                                packet.pos.getX() + 0.5, packet.pos.getY() - 1.0, packet.pos.getZ() + 0.5,
                                80, 0.5, 0.7, 0.5, 0.15);
                        player.server.getPlayerList().broadcastSystemMessage(Component.literal(
                                "World Condenser committed " + tx + " by " + player.getGameProfile().getName()
                                        + "; all world and player state will be archived and reset."), false);
                    }
                    case RECOVER_INVALID -> {
                        requirePhysicalMenu(player, menu);
                        if (!SchematicLibrary.validDigest(packet.value)) throw new PrestigeService.RejectedArgument("recovery requires the displayed target token");
                        PrestigeService.recoverInvalid(player, packet.pos, packet.value);
                        player.displayClientMessage(Component.literal("Discarded invalid uncommitted Prestige state."), false);
                    }
                    case DOWNLOAD -> {
                        if (packet.downloadToken <= 0) throw new PrestigeService.RejectedArgument("invalid schematic download request");
                        SchematicLibrary.Entry entry = SchematicLibrary.entry(player.server, packet.value);
                        byte[] data;
                        try { data = SchematicLibrary.download(player.server, entry, new java.util.HashMap<>()); }
                        catch (java.io.IOException error) {
                            PrestigeMod.LOGGER.warn("Manual schematic download failed for {}", entry.id(), error);
                            data = new byte[0];
                        }
                        sendDownload(player, entry, data, packet.downloadToken, false, 1, 1);
                    }
                    case REMOVE -> PrestigeService.remove(player, packet.value);
                }
                if (packet.action != Action.REFRESH_RESET && packet.action != Action.REFRESH_SCHEMATICS
                        && packet.action != Action.REFRESH_PERKS) {
                    if (PlaytestDiagnostics.LOG.enabled("condenser")) PlaytestDiagnostics.LOG.event("condenser", "condenser.action", "server",
                            "applied", "native_action", () -> com.goodcontent.lineage.diagnostics.PlaytestLog.fields("action", packet.action));
                }
            } catch (Exception error) {
                if (!PrestigeService.reportOperationalFailure(error, "World Condenser action operation failed", PrestigeMod.LOGGER::warn)
                        && PlaytestDiagnostics.LOG.enabled("condenser")) PlaytestDiagnostics.LOG.event("condenser", "condenser.action", "server",
                        "rejected", "action_validation", () -> com.goodcontent.lineage.diagnostics.PlaytestLog.fields("action", packet.action));
                player.displayClientMessage(Component.literal("World Condenser refused: " + error.getMessage()), false);
            }
            switch (packet.action) {
                case SET_BIOME_1, SET_BIOME_2, SET_BIOME_3, STAGE, CANCEL, COMMIT -> sendState(player, ViewKind.RESET, false);
                case TOGGLE_PERK -> sendState(player, ViewKind.PERKS, false);
                case REMOVE -> sendState(player, ViewKind.SCHEMATICS, false);
                default -> { }
            }
        }

        private static void requirePhysicalMenu(ServerPlayer player, WorldCondenserMenu menu) {
            if (menu.remote() || !menu.isInOriginalDimension(player) || !menu.stillValid(player)) {
                throw new PrestigeService.Rejected("destructive actions require a nearby physical World Condenser menu");
            }
        }
    }

    public record PublishPacket(BlockPos pos, String name, byte[] compressedNbt) {
        public PublishPacket {
            compressedNbt = compressedNbt == null ? null : compressedNbt.clone();
        }

        @Override public byte[] compressedNbt() {
            return compressedNbt == null ? null : compressedNbt.clone();
        }

        static void encode(PublishPacket packet, FriendlyByteBuf buffer) {
            if (packet.compressedNbt == null || packet.compressedNbt.length > SchematicLibrary.MAX_BYTES) {
                throw new IllegalArgumentException("schematic publication payload is outside the size limit");
            }
            buffer.writeBlockPos(packet.pos);
            buffer.writeUtf(packet.name, 256);
            buffer.writeByteArray(packet.compressedNbt);
        }

        static PublishPacket decode(FriendlyByteBuf buffer) {
            return new PublishPacket(buffer.readBlockPos(), buffer.readUtf(256),
                    buffer.readByteArray((int) SchematicLibrary.MAX_BYTES));
        }

        static void handle(PublishPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.setPacketHandled(true);
            ServerPlayer player = context.getSender();
            if (player == null || !(player.containerMenu instanceof WorldCondenserMenu menu)
                    || !menu.pos().equals(packet.pos)) return;
            if (!PrestigeService.supportsPrestigeReset(player.server)) {
                player.displayClientMessage(Component.literal("Prestige is disabled in single-player."), false);
                return;
            }
            try {
                SchematicLibrary.Entry entry = PrestigeService.publish(player, packet.name, packet.compressedNbt);
                if (PlaytestDiagnostics.LOG.enabled("schematics")) PlaytestDiagnostics.LOG.event("schematics", "schematic.publish", "server",
                        "published", "library_commit", null);
                player.displayClientMessage(Component.literal("Published lineage schematic " + entry.originalName()), false);
            } catch (Exception error) {
                String message = safeError(error);
                if (!PrestigeService.reportOperationalFailure(error, "World Condenser schematic publication operation failed", PrestigeMod.LOGGER::warn)
                        && PlaytestDiagnostics.LOG.enabled("schematics")) PlaytestDiagnostics.LOG.event("schematics", "schematic.publish", "server",
                        "rejected", "publication_validation", null);
                player.displayClientMessage(Component.literal("World Condenser refused: " + message), false);
            }
            sendState(player, ViewKind.SCHEMATICS, false);
        }
    }

    public record ClientEntry(String id, String author, String name, long size, String sha256) {}
    public record StatePacket(ViewKind view, String error, String status, String worldName, BlockPos pos, long total, long generation, List<String> selectedBiomes,
                              String author, boolean operator, PrestigeService.Recovery recovery, List<String> biomes,
                              List<ClientEntry> published, List<String> perks, int perkBudget, String recoveryToken, int menuId) {
        public StatePacket {
            if (menuId < 0) throw new IllegalArgumentException("invalid condenser menu ID");
            selectedBiomes = List.copyOf(selectedBiomes);
            if (!selectedBiomes.isEmpty()) PrestigeContracts.validateBiomes(selectedBiomes);
        }
        boolean matches(int currentMenu, BlockPos currentPos, ViewKind currentView) {
            return CondenserInteractionState.matches(menuId, pos, view, currentMenu, currentPos, currentView);
        }
        StatePacket(PrestigeService.View state, BlockPos pos, ViewKind view, int menuId) {
            this(view, "", state.status(), state.worldName(), pos, state.lineage().totalPrestiges(), state.lineage().generation(),
                    state.selectedBiomes(), state.author(), state.operator(), PrestigeService.Recovery.NONE, state.allowedBiomes(),
                    state.published().stream().map(entry -> new ClientEntry(entry.id(), entry.author(), entry.originalName(),
                            entry.size(), entry.sha256())).toList(), state.perkBuild().ids(), state.perkBuild().budget(), "", menuId);
        }
        static StatePacket failure(BlockPos pos, ViewKind view, int menuId, String error, boolean operator, PrestigeService.RecoveryOffer recovery) {
            return new StatePacket(view, error, "unavailable", "", pos, 0, 0, List.of(), "", operator, recovery.action(),
                    List.of(), List.of(), List.of(), 0, recovery.token(), menuId);
        }
        static void encode(StatePacket packet, FriendlyByteBuf buffer) {
            PrestigeLimits.requireSize("selected biome preferences", packet.selectedBiomes, 3);
            PrestigeLimits.requireSize("biomes", packet.biomes, PrestigeLimits.MAX_BIOMES);
            PrestigeLimits.requireSize("published", packet.published, SchematicLibrary.MAX_PUBLISHED);
            PrestigeLimits.requireSize("perks", packet.perks, PrestigePerks.Perk.values().length);
            buffer.writeEnum(packet.view); buffer.writeUtf(packet.error, 256);
            buffer.writeUtf(packet.status, 64); buffer.writeUtf(packet.worldName, 128); buffer.writeBlockPos(packet.pos);
            buffer.writeLong(packet.total);
            buffer.writeLong(packet.generation);
            buffer.writeCollection(packet.selectedBiomes, (out, value) -> out.writeUtf(value, 256));
            buffer.writeUtf(packet.author, 32);
            buffer.writeBoolean(packet.operator);
            buffer.writeEnum(packet.recovery);
            buffer.writeCollection(packet.biomes, (out, value) -> out.writeUtf(value, 256));
            buffer.writeCollection(packet.published, (out, entry) -> {
                out.writeUtf(entry.id, 64); out.writeUtf(entry.author, 32); out.writeUtf(entry.name, 256);
                out.writeLong(entry.size); out.writeUtf(entry.sha256, 64);
            });
            buffer.writeCollection(packet.perks, (out, value) -> out.writeUtf(value, 32));
            buffer.writeVarInt(packet.perkBudget);
            buffer.writeUtf(packet.recoveryToken, 64);
            buffer.writeVarInt(packet.menuId);
        }
        static StatePacket decode(FriendlyByteBuf buffer) {
            ViewKind view = buffer.readEnum(ViewKind.class); String error = buffer.readUtf(256);
            String status = buffer.readUtf(64); String worldName = buffer.readUtf(128); BlockPos pos = buffer.readBlockPos();
            long total = buffer.readLong();
            long generation = buffer.readLong();
            List<String> selected = readBounded(buffer, 3, in -> in.readUtf(256));
            String author = buffer.readUtf(32);
            boolean operator = buffer.readBoolean();
            PrestigeService.Recovery recovery = buffer.readEnum(PrestigeService.Recovery.class);
            List<String> biomes = readBounded(buffer, PrestigeLimits.MAX_BIOMES, in -> in.readUtf(256));
            List<ClientEntry> entries = readBounded(buffer, SchematicLibrary.MAX_PUBLISHED, PrestigeNetwork::readClientEntry);
            List<String> perks = readBounded(buffer, PrestigePerks.Perk.values().length, in -> in.readUtf(32));
            int budget = buffer.readVarInt();
            return new StatePacket(view, error, status, worldName, pos, total, generation, selected, author, operator, recovery,
                    biomes, entries, perks, budget, buffer.readUtf(64), buffer.readVarInt());
        }
        static void handle(StatePacket packet, Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get(); context.setPacketHandled(true);
            PrestigeClientState.accept(context.getNetworkManager(), packet);
        }
    }

    private static ClientEntry readClientEntry(FriendlyByteBuf in) {
        ClientEntry entry = new ClientEntry(in.readUtf(64), in.readUtf(32), in.readUtf(256), in.readLong(), in.readUtf(64));
        SchematicLibrary.validateEntry(entry.id, entry.author, entry.name, entry.size, entry.sha256);
        return entry;
    }

    private static <T> List<T> readBounded(FriendlyByteBuf buffer, int maximum, Function<FriendlyByteBuf, T> reader) {
        int count = buffer.readVarInt();
        PrestigeLimits.requireCount("packet collection", count, maximum);
        List<T> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) result.add(reader.apply(buffer));
        return List.copyOf(result);
    }

    public record SyncManifestPacket(List<ClientEntry> entries) {
        public SyncManifestPacket {
            entries = List.copyOf(entries);
            PrestigeLimits.requireSize("schematic manifest", entries, SchematicLibrary.MAX_PUBLISHED);
            HashSet<String> ids = new HashSet<>();
            for (ClientEntry entry : entries) {
                SchematicLibrary.validateEntry(entry.id, entry.author, entry.name, entry.size, entry.sha256);
                if (!ids.add(entry.id)) throw new IllegalArgumentException("duplicate schematic manifest entry");
            }
        }
        static void encode(SyncManifestPacket packet, FriendlyByteBuf buffer) {
            PrestigeLimits.requireSize("schematic manifest", packet.entries, SchematicLibrary.MAX_PUBLISHED);
            buffer.writeCollection(packet.entries, (out, entry) -> { out.writeUtf(entry.id, 64); out.writeUtf(entry.author, 32); out.writeUtf(entry.name, 256); out.writeLong(entry.size); out.writeUtf(entry.sha256, 64); });
        }
        static SyncManifestPacket decode(FriendlyByteBuf buffer) { return new SyncManifestPacket(readBounded(buffer, SchematicLibrary.MAX_PUBLISHED,
                in -> new ClientEntry(in.readUtf(64), in.readUtf(32), in.readUtf(256), in.readLong(), in.readUtf(64)))); }
        static void handle(SyncManifestPacket packet, Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get(); context.setPacketHandled(true);
            PrestigeClientState.acceptManifest(context.getNetworkManager(), packet.entries);
        }
    }
    public record SyncRequestPacket(long token, List<String> ids) {
        static void encode(SyncRequestPacket packet, FriendlyByteBuf buffer) {
            PrestigeLimits.requireSize("schematic request", packet.ids, SchematicLibrary.MAX_PUBLISHED);
            buffer.writeVarLong(packet.token);
            buffer.writeCollection(packet.ids, (out, id) -> out.writeUtf(id, 64));
        }
        static SyncRequestPacket decode(FriendlyByteBuf buffer) {
            return new SyncRequestPacket(buffer.readVarLong(), readBounded(buffer, SchematicLibrary.MAX_PUBLISHED, in -> in.readUtf(64)));
        }
        static void handle(SyncRequestPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get(); context.setPacketHandled(true); ServerPlayer player = context.getSender(); if (player == null) return;
            Connection connection = context.getNetworkManager();
            if (!PrestigeService.supportsPrestigeReset(player.server) || packet.token <= 0 || packet.ids.isEmpty()
                    || player.connection.connection != connection || SYNC_QUEUES.containsKey(connection)) return;
            var offered = SYNC_OFFERS.get(connection);
            if (offered == null || offered.server != player.server) return;
            HashSet<String> requested = new HashSet<>(packet.ids);
            ArrayDeque<SchematicLibrary.Entry> queue = new ArrayDeque<>();
            offered.entries.stream().filter(entry -> requested.contains(entry.id())).forEach(queue::add);
            if (queue.size() != packet.ids.size()) return;
            SYNC_OFFERS.remove(connection);
            SYNC_QUEUES.put(connection, new SyncBatch(player.server, player.getUUID(), packet.token, queue));
        }
    }
    public record DownloadPacket(String author, String name, String sha256, byte[] data, long token, boolean automatic, int ordinal, int total) {
        static void encode(DownloadPacket packet, FriendlyByteBuf buffer) {
            buffer.writeUtf(packet.author, 32); buffer.writeUtf(packet.name, 256); buffer.writeUtf(packet.sha256, 64);
            buffer.writeByteArray(packet.data); buffer.writeVarLong(packet.token);
            buffer.writeBoolean(packet.automatic); buffer.writeVarInt(packet.ordinal); buffer.writeVarInt(packet.total);
        }
        static DownloadPacket decode(FriendlyByteBuf buffer) {
            return new DownloadPacket(buffer.readUtf(32), buffer.readUtf(256), buffer.readUtf(64),
                    buffer.readByteArray((int) SchematicLibrary.MAX_BYTES), buffer.readVarLong(),
                    buffer.readBoolean(), buffer.readVarInt(), buffer.readVarInt());
        }
        static void handle(DownloadPacket packet, Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get(); context.setPacketHandled(true);
            PrestigeClientState.saveDownload(context.getNetworkManager(), packet);
        }
    }

    private static final class SyncBatch {
        private final ArrayDeque<SchematicLibrary.Entry> entries;
        private final int total;
        private final long token;
        private final net.minecraft.server.MinecraftServer server;
        private final UUID player;
        private int sent;
        private SyncBatch(net.minecraft.server.MinecraftServer server, UUID player, long token, ArrayDeque<SchematicLibrary.Entry> entries) {
            this.server = server; this.player = player; this.token = token; this.entries = entries; this.total = entries.size();
        }
    }
}
