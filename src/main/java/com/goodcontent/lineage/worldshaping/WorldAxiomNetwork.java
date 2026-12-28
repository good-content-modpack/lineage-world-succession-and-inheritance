package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.WorldCondenserMenu;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Bounded, revisioned server authority. No payload can specify entities, genomes, coordinates or item counts. */
public final class WorldAxiomNetwork {
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder.named(new ResourceLocation("lineage", "world_axioms_v1"))
        .networkProtocolVersion(() -> "3").clientAcceptedVersions("3"::equals).serverAcceptedVersions("3"::equals).simpleChannel();
    private static final WeakHashMap<ServerPlayer, Long> LAST = new WeakHashMap<>();
    private static final WeakHashMap<ServerPlayer, AxiomView> LAST_VIEW = new WeakHashMap<>();
    private static long nextRequest;
    public static BiConsumer<AxiomView, Boolean> clientReceiver = (ignored, open) -> {};
    private WorldAxiomNetwork() {}
    public static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER).encoder(Request::encode).decoder(Request::decode).consumerMainThread(Request::handle).add();
        CHANNEL.messageBuilder(State.class, 1, NetworkDirection.PLAY_TO_CLIENT).encoder(State::encode).decoder(State::decode).consumerMainThread(State::handle).add();
    }
    private enum Action { REFRESH, TOGGLE, CONFIGURE, NOMINATE, CLAIM, DISCARD_INVALID, OPEN }
    public static long refresh() { return request(Action.REFRESH, null, "", new CompoundTag()); }
    public static long requestOpen() { return request(Action.OPEN, null, "", new CompoundTag()); }
    public static long toggle(AxiomView view, String id) { return request(Action.TOGGLE, view, id, new CompoundTag()); }
    public static long configure(AxiomView view, String id, CompoundTag tag) { return request(Action.CONFIGURE, view, id, tag); }
    public static long nominate(AxiomView view, String id) { return request(Action.NOMINATE, view, id, new CompoundTag()); }
    public static long claim(AxiomView view, String id, CompoundTag tag) { return request(Action.CLAIM, view, id, tag); }
    public static long discardInvalid(AxiomView view) { return request(Action.DISCARD_INVALID, view, view.discardToken(), new CompoundTag()); }
    private static long request(Action action, AxiomView basis, String id, CompoundTag tag) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player == null || !(player.containerMenu instanceof WorldCondenserMenu menu)
                || (basis != null && basis.menuId() != menu.containerId)) return 0;
        nextRequest = Math.incrementExact(nextRequest);
        CHANNEL.sendToServer(new Request(action, nextRequest, menu.containerId,
                basis == null ? new AxiomView.Basis(-1, -1, -1) : basis.basis(), id, tag.copy()));
        return nextRequest;
    }
    public static void send(ServerPlayer player, String error) { send(player, error, 0, false); }
    public static void openFromCommand(ServerPlayer player) {
        if (player.containerMenu instanceof WorldCondenserMenu) send(player, "", 0, true);
    }
    private static void send(ServerPlayer player, String error, long response, boolean open) {
        AxiomView view = AxiomView.loadResponse(() -> WorldAxiomService.view(player, error),
                detail -> failedView(player, detail, true));
        sendView(player, view.responding(response, player.containerMenu.containerId, view.error()), open);
    }
    private static AxiomView failedView(ServerPlayer player, String error, boolean checkRecovery) {
        long generation = 0;
        String discard = "";
        if (checkRecovery) {
            try {
                generation = com.goodcontent.lineage.PrestigeService.lineage(player.server).generation();
                discard = WorldAxiomService.recoverableDraft(player);
            } catch (Exception failure) { /* Unknown, unavailable or unauthorized does not permit discard. */ }
        }
        return new AxiomView(generation, 0, !discard.isEmpty(), true, Set.of(), new CompoundTag(), error,
                "No current world-law data; refresh to verify state.", Set.of(), new CompoundTag(),
                WorldAxiomService.draftEpoch(player.server), 0, player.containerMenu.containerId, false, discard);
    }
    private static void sendView(ServerPlayer player, AxiomView view, boolean open) {
        try {
            CHANNEL.sendTo(new State(view, open), player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
            LAST_VIEW.put(player, view);
        } catch (RuntimeException delivery) {
            LAST_VIEW.remove(player);
            // Delivery failure is not a service failure and must never be treated as a rollback.
            try { player.sendSystemMessage(net.minecraft.network.chat.Component.literal(AxiomView.UNAVAILABLE)); }
            catch (RuntimeException notification) { if (notification != delivery) delivery.addSuppressed(notification); }
            com.goodcontent.lineage.PrestigeMod.LOGGER.warn("Could not send world-law view for request {}", view.response(), delivery);
        }
    }
    private static String safe(Exception error) { String text = error.getMessage(); if (text == null) text = error.getClass().getSimpleName(); return text.substring(0, Math.min(512, text.length())); }
    private record Request(Action action, long response, int menuId, AxiomView.Basis basis, String id, CompoundTag tag) {
        private static void encode(Request value, FriendlyByteBuf out) {
            out.writeEnum(value.action()); out.writeVarLong(value.response()); out.writeVarInt(value.menuId());
            out.writeLong(value.basis().generation()); out.writeLong(value.basis().epoch()); out.writeLong(value.basis().revision());
            out.writeUtf(value.id(), 64);
            if (value.tag().getAllKeys().size() > 5) throw new IllegalArgumentException("Too many request fields");
            out.writeVarInt(value.tag().getAllKeys().size());
            for (String key : new TreeSet<>(value.tag().getAllKeys())) {
                if (!value.tag().contains(key, Tag.TAG_STRING)) throw new IllegalArgumentException("Request values must be strings");
                out.writeUtf(key, 32); out.writeUtf(value.tag().getString(key), 1027);
            }
        }
        private static Request decode(FriendlyByteBuf in) {
            Action action = in.readEnum(Action.class); long response = in.readVarLong(); int menu = in.readVarInt();
            if (response <= 0 || menu < 0) throw new IllegalArgumentException("Invalid world-law request correlation");
            var basis = new AxiomView.Basis(in.readLong(), in.readLong(), in.readLong()); String id = in.readUtf(64);
            int count = in.readVarInt(); if (count < 0 || count > 5) throw new IllegalArgumentException("Too many request fields");
            CompoundTag tag = new CompoundTag();
            for (int i = 0; i < count; i++) { String key = in.readUtf(32); if (tag.contains(key)) throw new IllegalArgumentException("Duplicate request field"); tag.putString(key, in.readUtf(1027)); }
            return new Request(action, response, menu, basis, id, tag);
        }
        private static void handle(Request request, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get(); context.setPacketHandled(true); ServerPlayer player = context.getSender();
            if (player == null || !(player.containerMenu instanceof WorldCondenserMenu menu) || request.menuId() != menu.containerId) return;
            try {
                long tick = player.server.overworld().getGameTime();
                if (!AxiomRequestOrdering.admitted(tick, LAST.get(player))) {
                    String error = "World-law request sent too quickly; try again";
                    AxiomView prior = LAST_VIEW.get(player);
                    if (prior == null || prior.menuId() != menu.containerId) prior = failedView(player, error, false);
                    sendView(player, prior.responding(request.response(), menu.containerId, error), false);
                    return;
                }
                LAST.put(player, tick);
                if (request.action() == Action.REFRESH || request.action() == Action.OPEN) {
                    if (!player.server.isDedicatedServer()) throw new IllegalStateException("World Axioms require a dedicated server");
                } else {
                    WorldAxiomService.requireAccess(player, true);
                    WorldAxiomService.requireViewBasis(player.server, request.basis());
                    switch (request.action()) {
                        case TOGGLE -> WorldAxiomService.toggle(player, request.basis().revision(), request.id());
                        case CONFIGURE -> WorldAxiomService.configure(player, request.basis().revision(), request.id(), request.tag());
                        case NOMINATE -> WorldAxiomService.nominate(player, request.basis().revision(), request.id());
                        case CLAIM -> WorldAxiomService.claim(player, request.id(), request.tag());
                        case DISCARD_INVALID -> WorldAxiomService.recoverDraft(player, request.id());
                        default -> throw new IllegalStateException("Unsupported world-law action");
                    }
                }
                send(player, "", request.response(), request.action() == Action.OPEN);
            } catch (Exception error) { send(player, safe(error), request.response(), request.action() == Action.OPEN); }
        }
    }
    private record State(AxiomView view, boolean open) {
        private static void encode(State state, FriendlyByteBuf out) {
            AxiomView view = state.view(); CompoundTag tag = new CompoundTag();
            tag.putLong("generation", view.generation()); tag.putLong("revision", view.revision()); tag.putBoolean("operator", view.operator()); tag.putBoolean("locked", view.locked());
            tag.putLong("draftEpoch", view.draftEpoch()); tag.putLong("response", view.response()); tag.putInt("menu", view.menuId());
            tag.putBoolean("loaded", view.loaded()); tag.putString("discardToken", view.discardToken()); tag.putBoolean("open", state.open());
            ListTag selected = new ListTag(); new TreeSet<>(view.selected()).forEach(id -> selected.add(StringTag.valueOf(id))); tag.put("selected", selected);
            ListTag active = new ListTag(); new TreeSet<>(view.active()).forEach(id -> active.add(StringTag.valueOf(id))); tag.put("active", active);
            tag.put("configuration", view.configuration()); tag.put("activeConfiguration", view.activeConfiguration());
            tag.putString("error", view.error()); tag.putString("forecast", view.forecast()); out.writeNbt(tag);
        }
        private static State decode(FriendlyByteBuf in) {
            if (in.readableBytes() > AxiomContracts.MAX_BYTES * 2) throw new IllegalArgumentException("Oversized world-law view");
            CompoundTag tag = in.readNbt(); if (tag == null) throw new IllegalArgumentException("Missing world-law view");
            Set<String> selected = ids(tag.getList("selected", Tag.TAG_STRING)), active = ids(tag.getList("active", Tag.TAG_STRING));
            return new State(new AxiomView(tag.getLong("generation"), tag.getLong("revision"), tag.getBoolean("operator"), tag.getBoolean("locked"), selected,
                tag.getCompound("configuration"), tag.getString("error"), tag.getString("forecast"), active, tag.getCompound("activeConfiguration"),
                tag.getLong("draftEpoch"), tag.getLong("response"), tag.getInt("menu"), tag.getBoolean("loaded"), tag.getString("discardToken")), tag.getBoolean("open"));
        }
        private static Set<String> ids(ListTag values) {
            if (values.size() > 24) throw new IllegalArgumentException("Too many view IDs");
            Set<String> ids = new TreeSet<>(); for (int i = 0; i < values.size(); i++) { String id = values.getString(i); AxiomCatalog.node(id); if (!ids.add(id)) throw new IllegalArgumentException("Duplicate view ID"); } return ids;
        }
        private static void handle(State packet, Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get(); context.setPacketHandled(true);
            var client = net.minecraft.client.Minecraft.getInstance();
            if (client.getConnection() != null && client.getConnection().getConnection() == context.getNetworkManager()
                    && client.player != null && client.player.containerMenu instanceof WorldCondenserMenu menu
                    && menu.containerId == packet.view().menuId()) clientReceiver.accept(packet.view(), packet.open());
        }
    }
}
