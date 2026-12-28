package com.goodcontent.lineage;

import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.cannon.SchematicannonMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public final class SchematicannonSubstitutionNetwork {
    private static final String VERSION = "3"; // Fallback values are now shared estimates, not per-row allocations.
    private static final java.util.LinkedHashMap<ServerPlayer, RequestPacket> PENDING = new java.util.LinkedHashMap<>();
    private static final java.util.WeakHashMap<ServerPlayer, Long> LAST_EDIT = new java.util.WeakHashMap<>();
    private static final int STATE_REPLIES_PER_TICK = 4;
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(PrestigeMod.MOD_ID, "schematicannon_substitutions"))
            .networkProtocolVersion(() -> VERSION).clientAcceptedVersions(VERSION::equals)
            .serverAcceptedVersions(VERSION::equals).simpleChannel();
    private static int discriminator;

    public enum EditKind { SET, CLEAR, CLEAR_ALL }

    private SchematicannonSubstitutionNetwork() {}

    public static void register() {
        CHANNEL.messageBuilder(RequestPacket.class, discriminator++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RequestPacket::encode).decoder(RequestPacket::decode).consumerMainThread(RequestPacket::handle).add();
        CHANNEL.messageBuilder(EditPacket.class, discriminator++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(EditPacket::encode).decoder(EditPacket::decode).consumerMainThread(EditPacket::handle).add();
        CHANNEL.messageBuilder(StatePacket.class, discriminator++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(StatePacket::encode).decoder(StatePacket::decode).consumerMainThread(StatePacket::handle).add();
    }

    static void request(int menu, BlockPos pos) { CHANNEL.sendToServer(new RequestPacket(menu, pos)); }
    static void edit(EditKind kind, int menu, BlockPos pos, ResourceLocation source, ResourceLocation target) {
        CHANNEL.sendToServer(new EditPacket(kind, menu, pos, source, target));
    }

    private record Snapshot(List<SchematicannonSubstitutions.Row> rows, Map<ResourceLocation, ResourceLocation> rules) {}

    static void tick(net.minecraft.server.MinecraftServer server) {
        var snapshots = new java.util.IdentityHashMap<SchematicannonBlockEntity, Snapshot>();
        SchematicSyncSlice.drain(PENDING, STATE_REPLIES_PER_TICK, (player, request) -> {
            if (player.server != server) return true;
            if (server.getPlayerList().getPlayer(player.getUUID()) != player) return false;
            SchematicannonBlockEntity cannon = openCannon(player, request.menu, request.pos);
            if (cannon == null) return false;
            try {
                Snapshot snapshot = snapshots.computeIfAbsent(cannon, value -> {
                    var rules = ((SchematicannonSubstitutionAccess) value).worldLifecycleManager$substitutions();
                    return new Snapshot(SchematicannonSubstitutions.evaluate(value, rules), rules);
                });
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new StatePacket(request.menu, cannon.getBlockPos(), snapshot.rows, snapshot.rules));
            } catch (RuntimeException error) { PrestigeMod.LOGGER.warn("Failed to send Schematicannon substitution state", error); }
            return false;
        });
    }

    static void stop(net.minecraft.server.MinecraftServer server) {
        PENDING.keySet().removeIf(player -> player.server == server);
        LAST_EDIT.keySet().removeIf(player -> player.server == server);
    }

    private static SchematicannonBlockEntity openCannon(ServerPlayer player, int menuId, BlockPos pos) {
        if (!(player.containerMenu instanceof SchematicannonMenu menu) || menu.contentHolder == null
                || !SchematicannonPanelScope.matches(menu.containerId, menu.contentHolder.getBlockPos(), menuId, pos)) return null;
        if (player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) > 64 || !menu.stillValid(player)
                || !player.level().isLoaded(pos) || player.level().getBlockEntity(pos) != menu.contentHolder) return null;
        return menu.contentHolder;
    }

    public record RequestPacket(int menu, BlockPos pos) {
        static void encode(RequestPacket packet, FriendlyByteBuf buffer) { buffer.writeVarInt(packet.menu); buffer.writeBlockPos(packet.pos); }
        static RequestPacket decode(FriendlyByteBuf buffer) { return new RequestPacket(buffer.readVarInt(), buffer.readBlockPos()); }
        static void handle(RequestPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get(); context.setPacketHandled(true);
            ServerPlayer player = context.getSender();
            if (player == null) return;
            if (openCannon(player, packet.menu, packet.pos) != null) PENDING.put(player, packet);
        }
    }

    public record EditPacket(EditKind kind, int menu, BlockPos pos, ResourceLocation source, ResourceLocation target) {
        static void encode(EditPacket packet, FriendlyByteBuf buffer) {
            buffer.writeEnum(packet.kind); buffer.writeVarInt(packet.menu); buffer.writeBlockPos(packet.pos);
            buffer.writeBoolean(packet.source != null); if (packet.source != null) buffer.writeResourceLocation(packet.source);
            buffer.writeBoolean(packet.target != null); if (packet.target != null) buffer.writeResourceLocation(packet.target);
        }
        static EditPacket decode(FriendlyByteBuf buffer) {
            EditKind kind = buffer.readEnum(EditKind.class); int menu = buffer.readVarInt(); BlockPos pos = buffer.readBlockPos();
            ResourceLocation source = buffer.readBoolean() ? buffer.readResourceLocation() : null;
            ResourceLocation target = buffer.readBoolean() ? buffer.readResourceLocation() : null;
            return new EditPacket(kind, menu, pos, source, target);
        }
        static void handle(EditPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get(); context.setPacketHandled(true);
            ServerPlayer player = context.getSender();
            if (player == null) return;
            SchematicannonBlockEntity cannon = openCannon(player, packet.menu, packet.pos);
            if (cannon == null) return;
            PENDING.put(player, new RequestPacket(packet.menu, packet.pos));
            if (player.isSpectator()) return; // Open menus can survive a game-mode change; keep replies read-only.
            long now = player.level().getGameTime();
            Long last = LAST_EDIT.get(player);
            if (last != null && now >= last && now - last < 2) return;
            LAST_EDIT.put(player, now);
            var access = (SchematicannonSubstitutionAccess) cannon;
            try {
                if (packet.kind == EditKind.CLEAR_ALL) access.worldLifecycleManager$clearSubstitutions();
                else if (packet.source != null && packet.kind == EditKind.CLEAR) access.worldLifecycleManager$clearSubstitution(packet.source);
                else if (packet.kind == EditKind.SET && packet.source != null && packet.target != null
                        && isCurrentSource(cannon, packet.source) && carriedTarget(player, packet.target)) {
                    access.worldLifecycleManager$setSubstitution(packet.source, packet.target, player.getUUID());
                }
            } catch (IllegalArgumentException error) {
                if (PlaytestDiagnostics.LOG.enabled("substitution")) PlaytestDiagnostics.LOG.event("substitution", "schematicannon.rule_edit", "server",
                        "rejected", "invalid_rule", null);
            } catch (IllegalStateException error) {
                PrestigeMod.LOGGER.warn("Schematicannon substitution operation failed", error);
            }
        }
    }

    private static boolean isCurrentSource(SchematicannonBlockEntity cannon, ResourceLocation source) {
        if (!BuiltInRegistries.BLOCK.containsKey(source)) return false;
        var block = BuiltInRegistries.BLOCK.get(source);
        return cannon.checklist.required.getInt(block.asItem()) > 0 && SchematicannonSubstitutions.eligible(block.defaultBlockState());
    }

    private static boolean carriedTarget(ServerPlayer player, ResourceLocation target) {
        ItemStack carried = player.containerMenu.getCarried();
        return carried.getItem() instanceof BlockItem item && BuiltInRegistries.BLOCK.getKey(item.getBlock()).equals(target);
    }

    public record StatePacket(int menu, BlockPos pos, List<SchematicannonSubstitutions.Row> rows,
                              Map<ResourceLocation, ResourceLocation> rules) {
        static void encode(StatePacket packet, FriendlyByteBuf buffer) {
            if (packet.rows.size() > SchematicannonSubstitutions.MAX_ROWS || packet.rules.size() > SchematicannonSubstitutions.MAX_RULES) {
                throw new IllegalArgumentException("oversized Schematicannon substitution state");
            }
            buffer.writeVarInt(packet.menu); buffer.writeBlockPos(packet.pos);
            buffer.writeCollection(packet.rows, (out, row) -> {
                out.writeResourceLocation(row.source()); out.writeVarInt(row.required()); out.writeVarInt(row.available());
                out.writeBoolean(row.target() != null); if (row.target() != null) out.writeResourceLocation(row.target());
                out.writeVarInt(row.fallbackAvailable()); out.writeVarInt(row.fallbackNeeded());
                out.writeVarInt(row.covered()); out.writeVarInt(row.uncovered());
            });
            buffer.writeMap(packet.rules, FriendlyByteBuf::writeResourceLocation, FriendlyByteBuf::writeResourceLocation);
        }
        static StatePacket decode(FriendlyByteBuf buffer) {
            int menu = buffer.readVarInt(); BlockPos pos = buffer.readBlockPos();
            int rowCount = boundedCount(buffer, SchematicannonSubstitutions.MAX_ROWS);
            java.util.ArrayList<SchematicannonSubstitutions.Row> rows = new java.util.ArrayList<>(rowCount);
            for (int index = 0; index < rowCount; index++) {
                ResourceLocation source = buffer.readResourceLocation(); int required = buffer.readVarInt(); int available = buffer.readVarInt();
                ResourceLocation target = buffer.readBoolean() ? buffer.readResourceLocation() : null;
                rows.add(new SchematicannonSubstitutions.Row(source, required, available, target,
                        buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt()));
            }
            int ruleCount = boundedCount(buffer, SchematicannonSubstitutions.MAX_RULES);
            java.util.LinkedHashMap<ResourceLocation, ResourceLocation> rules = new java.util.LinkedHashMap<>();
            for (int index = 0; index < ruleCount; index++) rules.put(buffer.readResourceLocation(), buffer.readResourceLocation());
            return new StatePacket(menu, pos, List.copyOf(rows), Map.copyOf(rules));
        }
        static int boundedCount(FriendlyByteBuf buffer, int maximum) {
            int count = buffer.readVarInt();
            if (count < 0 || count > maximum) throw new IllegalArgumentException("oversized Schematicannon substitution collection");
            return count;
        }
        static void handle(StatePacket packet, Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get(); context.setPacketHandled(true);
            SchematicannonSubstitutionClient.accept(context.getNetworkManager(), packet);
        }
    }
}
