package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.PrestigeMod;
import com.goodcontent.lineage.worldshaping.inheritance.InheritanceAdapters;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Communal exactly-once delivery using WAL + atomically saved player receipt/inventory pairs. */
public final class AxiomClaims {
    private record Pending(ServerLevel level, String id, String slot, CompoundTag data, UUID uuid, BlockPos pos) {
        boolean matches(Entity entity) { return InheritanceAdapters.matchesRestored(entity, level, id, slot, data, uuid); }
        Entity existing() { return InheritanceAdapters.existingEntity(level, id, slot, data, uuid); }
    }
    private record Release(MinecraftServer server, String id, String transaction) {}
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    private static final Map<Release, Integer> RELEASE_RETRIES = new HashMap<>();
    private static final Map<Release, AxiomJournal.Receipt> CONFIRMED_NATIVE_RELEASES = new HashMap<>();
    private static final int RELEASE_RETRY_TICKS = 100;
    private static final int RELEASE_ERROR_RETRY_TICKS = 600;
    private static final String ITEM_RECEIPTS = "WorldAxiomClaims";
    private AxiomClaims() {}
    public static void claim(ServerPlayer player, String id) throws IOException {
        MinecraftServer server = player.server;
        AxiomContracts.Build build = WorldAxiomService.active(server).orElseThrow();
        AxiomJournal journal = AxiomJournal.open(server);
        if (journal.completed(id)) {
            if (entityDelivery(id)) {
                if (!release(server, journal, id, build.transaction())) throw new IllegalStateException("This inheritance is saved; release awaits its original entities and a safe landing area");
            } else if (!journal.receipt(id).state().equals("released")) journal.released(id);
            throw new IllegalStateException("This communal inheritance was already claimed");
        }
        CompoundTag payload = WorldAxiomService.configuration(server, id);
        InheritanceAdapters.validate(server, id, payload);
        if (id.equals("seed_covenant") || id.equals("patient_hive")) claimItems(player, id, payload, build, journal);
        else claimEntities(player, id, payload, build, journal);
    }
    private static void claimItems(ServerPlayer player, String id, CompoundTag payload, AxiomContracts.Build build, AxiomJournal journal) throws IOException {
        String token = build.transaction() + "/" + id;
        AxiomJournal.Receipt receipt = journal.receipt(id);
        if (receipt != null && !receipt.actor().equals(player.getUUID().toString())) throw new IllegalStateException("A pending delivery is reserved for the original claiming operator; it will not be duplicated");
        CompoundTag markers = player.getPersistentData().getCompound(ITEM_RECEIPTS);
        if (markers.getBoolean(token)) {
            // A crash may have occurred after the atomic player save but before the communal receipt.
            AxiomDurability.savePlayer(player, token); journal.complete(id); journal.released(id); return;
        }
        List<ItemStack> stacks = InheritanceAdapters.items(player.serverLevel(), id, payload);
        if (stacks.isEmpty()) throw new IllegalStateException("Inheritance has no reconstructed items");
        if (!fits(player, stacks)) throw new IllegalStateException("Inventory is full; communal entitlement remains pending");
        journal.prepare(id, player.getUUID().toString(), player.serverLevel().dimension().location().toString(), player.blockPosition());
        for (ItemStack stack : stacks) if (!player.getInventory().add(stack.copy())) throw new IllegalStateException("Unexpected inventory mutation; pending delivery retained for recovery");
        markers.putBoolean(token, true); player.getPersistentData().put(ITEM_RECEIPTS, markers);
        // Minecraft writes the inventory and Forge persistent receipt in the SAME atomic player .dat.
        AxiomDurability.savePlayer(player, token);
        journal.complete(id); journal.released(id);
        player.containerMenu.broadcastChanges();
    }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer replacement) {
            copyItemReceipts(event.getOriginal().getPersistentData(), replacement.getPersistentData());
        }
    }

    static void copyItemReceipts(CompoundTag original, CompoundTag replacement) {
        if (!original.contains(ITEM_RECEIPTS, net.minecraft.nbt.Tag.TAG_COMPOUND)) return;
        CompoundTag from = original.getCompound(ITEM_RECEIPTS);
        var merged = replacement.getCompound(ITEM_RECEIPTS).copy();
        for (String token : from.getAllKeys()) {
            // A delivered receipt is monotonic. In particular, dying after the
            // inventory/receipt save cannot turn a prepared communal claim into a redelivery.
            if (from.getBoolean(token)) merged.putBoolean(token, true);
        }
        if (!merged.isEmpty()) replacement.put(ITEM_RECEIPTS, merged);
    }

    static boolean fits(ServerPlayer player, List<ItemStack> incoming) {
        List<ItemStack> slots = new ArrayList<>();
        for (int i = 0; i < 36; i++) slots.add(player.getInventory().getItem(i).copy());
        for (ItemStack source : incoming) {
            int remaining = source.getCount();
            for (ItemStack existing : slots) if (!existing.isEmpty() && ItemStack.isSameItemSameTags(existing, source)) {
                int space = Math.max(0, Math.min(64, existing.getMaxStackSize()) - existing.getCount());
                int moved = Math.min(space, remaining); existing.grow(moved); remaining -= moved;
            }
            for (int i = 0; remaining > 0 && i < slots.size(); i++) if (slots.get(i).isEmpty()) {
                int moved = Math.min(remaining, Math.min(64, source.getMaxStackSize())); ItemStack placed = source.copy(); placed.setCount(moved); slots.set(i, placed); remaining -= moved;
            }
            if (remaining > 0) return false;
        }
        return true;
    }
    private static void claimEntities(ServerPlayer player, String id, CompoundTag payload, AxiomContracts.Build build, AxiomJournal journal) throws IOException {
        AxiomJournal.Receipt receipt = journal.receipt(id);
        ServerLevel level; BlockPos anchor;
        if (receipt == null) {
            level = player.serverLevel(); anchor = safeAnchor(level, ((com.goodcontent.lineage.WorldCondenserMenu) player.containerMenu).pos(), id);
            receipt = journal.prepare(id, player.getUUID().toString(), level.dimension().location().toString(), anchor);
        } else {
            level = player.server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(receipt.dimension())));
            if (level == null) throw new IllegalStateException("Pending inheritance dimension is unavailable");
            anchor = receipt.anchor();
        }
        var delivery = delivery(level, anchor, id, payload, build.transaction());
        loadTerrain(delivery);
        // Validate every slot before touching any already present entity. A chunk's
        // terrain being loaded does not imply its saved entities have been indexed.
        List<Entity> existing = readyEntities(delivery, false);
        if (existing == null) throw new IllegalStateException("Pending inheritance needs loaded entities and a safe landing area; try again after clearing the original space");
        pin(delivery, existing);
        try {
            InheritanceAdapters.apply(level, anchor, id, payload, build.transaction());
            if (!player.server.saveEverything(false, true, true)) throw new IOException("Native inheritance save did not complete");
            AxiomDurability.verifyEntities(level, anchor, id, build.transaction());
            journal.complete(id);
        } catch (RuntimeException | IOException error) {
            // Every partial delivery stays pinned until replay. Conflicts were checked before this mutation block.
            try { player.server.saveEverything(false, true, true); }
            catch (RuntimeException saveError) { if (saveError != error) error.addSuppressed(saveError); }
            throw error;
        }
        if (!release(player.server, journal, id, build.transaction())) throw new IllegalStateException("Inheritance saved; release awaits a safe landing area");
    }

    private static boolean entityDelivery(String id) { return id.equals("ark") || id.equals("familiars_name"); }

    private static List<Pending> delivery(ServerLevel level, BlockPos anchor, String id, CompoundTag payload, String transaction) {
        var slots = InheritanceAdapters.entitySlots(id);
        var result = new ArrayList<Pending>();
        for (int i = 0; i < slots.size(); i++) {
            String slot = slots.get(i);
            result.add(new Pending(level, id, slot, (id.equals("ark") ? payload.getCompound(slot) : payload).copy(),
                    InheritanceAdapters.restoredUuid(transaction, id, slot), anchor.offset(i * 2, 0, 0)));
        }
        return result;
    }

    private static void loadTerrain(List<Pending> delivery) {
        for (Pending pending : delivery) pending.level().getChunk(pending.pos());
    }

    private static List<Entity> readyEntities(List<Pending> delivery, boolean requirePresent) {
        var found = new ArrayList<Entity>();
        for (Pending pending : delivery) {
            Entity existing = pending.existing(); // resolve collisions across levels, not just the expected level
            if (!pending.level().areEntitiesLoaded(ChunkPos.asLong(pending.pos())) || (requirePresent && existing == null)
                    || !safe(pending.level(), pending.pos(), pending.id(), existing)) return null;
            found.add(existing);
        }
        return found;
    }

    private static void pin(List<Pending> delivery, List<Entity> entities) {
        for (int i = 0; i < delivery.size(); i++) {
            Pending pending = delivery.get(i);
            PENDING.put(pending.uuid(), pending);
            Entity entity = entities.get(i);
            if (entity != null) {
                freeze(entity);
                entity.setPos(pending.pos().getX() + .5, pending.pos().getY(), pending.pos().getZ() + .5);
            }
        }
    }

    private static BlockPos safeAnchor(ServerLevel level, BlockPos condenser, String id) {
        for (int radius = 3; radius <= 8; radius++) for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            if (Math.abs(dx) != radius && Math.abs(dz) != radius) continue;
            for (int dy : new int[]{0, 1, -1, 2, -2}) {
                BlockPos pos = condenser.offset(dx, dy, dz);
                if (safe(level, pos, id, null) && (!id.equals("ark") || safe(level, pos.offset(2, 0, 0), id, null))) return pos;
            }
        }
        throw new IllegalStateException("No safe inheritance space near the Condenser; entitlement remains pending");
    }
    private static boolean safe(ServerLevel level, BlockPos pos, String id, Entity existing) {
        if (level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())) return false;
        for (int x = 0; x <= 1; x++) for (int z = 0; z <= 1; z++) {
            BlockPos p = pos.offset(x, 0, z);
            if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p)
                || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)
                || level.getBlockState(p.below()).is(Blocks.MAGMA_BLOCK) || level.getBlockState(p.below()).is(Blocks.CAMPFIRE)
                || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()
                || !level.getFluidState(p).isEmpty()) return false;
        }
        double x = pos.getX() + .5, y = pos.getY(), z = pos.getZ() + .5;
        var box = existing == null ? InheritanceAdapters.entityType(id).getAABB(x, y, z)
                : existing.getBoundingBox().move(x - existing.getX(), y - existing.getY(), z - existing.getZ());
        if (!level.getWorldBorder().isWithinBounds(box)
                || !level.hasChunkAt(BlockPos.containing(box.minX, box.minY, box.minZ))
                || !level.hasChunkAt(BlockPos.containing(box.maxX, box.maxY, box.maxZ))) return false;
        return level.noCollision(existing, box) && level.getEntities(existing, box, e -> e.isAlive() && !e.isSpectator()).isEmpty();
    }
    private static void freeze(Entity entity) {
        if (entity instanceof Mob mob) mob.setNoAi(true);
        entity.setInvulnerable(true); entity.setNoGravity(true); entity.setDeltaMovement(Vec3.ZERO);
    }
    private static boolean release(MinecraftServer server, AxiomJournal journal, String id, String transaction) throws IOException {
        AxiomJournal.Receipt receipt = journal.receipt(id);
        var key = new Release(server, id, transaction);
        if (receipt == null || !journal.completed(id)) throw new IOException("Inheritance applied receipt is no longer available");
        if (receipt.state().equals("released")) {
            for (String slot : InheritanceAdapters.entitySlots(id)) PENDING.remove(InheritanceAdapters.restoredUuid(transaction, id, slot));
            RELEASE_RETRIES.remove(key);
            CONFIRMED_NATIVE_RELEASES.remove(key);
            return true;
        }
        RELEASE_RETRIES.put(key, server.getTickCount() + RELEASE_RETRY_TICKS);
        var confirmed = CONFIRMED_NATIVE_RELEASES.get(key);
        if (confirmed != null) {
            if (!confirmed.equals(receipt)) throw new IOException("Applied inheritance receipt changed after native release");
            journal.released(id);
            RELEASE_RETRIES.remove(key);
            CONFIRMED_NATIVE_RELEASES.remove(key);
            return true;
        }
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(receipt.dimension())));
        if (level == null) throw new IllegalStateException("Inheritance release dimension is unavailable");
        var payload = WorldAxiomService.configuration(server, id);
        InheritanceAdapters.validate(server, id, payload);
        var delivery = delivery(level, receipt.anchor(), id, payload, transaction);
        var entities = readyEntities(delivery, true);
        if (entities == null) return false;
        pin(delivery, entities);
        for (Entity entity : entities) {
            if (entity instanceof Mob mob) mob.setNoAi(false);
            entity.setInvulnerable(false); entity.setNoGravity(false);
        }
        boolean nativeReleaseConfirmed = false;
        try {
            if (!server.saveEverything(false, true, true)) throw new IOException("Native inheritance release save did not complete");
            AxiomDurability.verifyReleasedEntities(level, receipt.anchor(), id, transaction);
            nativeReleaseConfirmed = true;
            CONFIRMED_NATIVE_RELEASES.put(key, receipt);
            journal.released(id);
        } finally {
            if (nativeReleaseConfirmed) {
                // If only journal publication failed, native entities are already durably
                // released. Retry just that exact receipt, without recalling moving entities.
                for (Pending pending : delivery) PENDING.remove(pending.uuid());
            } else for (Entity entity : entities) freeze(entity);
        }
        RELEASE_RETRIES.remove(key);
        CONFIRMED_NATIVE_RELEASES.remove(key);
        return true;
    }
    public static void recover(MinecraftServer server) throws IOException {
        if (WorldAxiomService.active(server).isEmpty()) return;
        String tx = WorldAxiomService.active(server).orElseThrow().transaction(); AxiomJournal journal = AxiomJournal.open(server);
        for (var entry : journal.receipts().entrySet()) {
            String id = entry.getKey(); AxiomJournal.Receipt receipt = entry.getValue();
            if (!entityDelivery(id) || receipt.state().equals("released")) continue;
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(receipt.dimension())));
            if (level == null) throw new IllegalStateException("Pending inheritance dimension missing");
            var payload = WorldAxiomService.configuration(server, id);
            InheritanceAdapters.validate(server, id, payload);
            var delivery = delivery(level, receipt.anchor(), id, payload, tx);
            // Check all known occupants before registering pin guards. The join guard independently
            // validates late entity sidecar loads, which may finish after the terrain load.
            for (Pending pending : delivery) pending.existing();
            for (Pending pending : delivery) PENDING.put(pending.uuid(), pending);
            loadTerrain(delivery);
            for (Pending pending : delivery) {
                Entity entity = pending.level().getEntity(pending.uuid());
                if (entity != null && pending.matches(entity)) freeze(entity);
            }
            if (journal.completed(id)) RELEASE_RETRIES.put(new Release(server, id, tx), server.getTickCount() + RELEASE_RETRY_TICKS);
        }
    }
    public static void clear(MinecraftServer server) {
        PENDING.values().removeIf(pending -> pending.level().getServer() == server);
        RELEASE_RETRIES.keySet().removeIf(release -> release.server() == server);
        CONFIRMED_NATIVE_RELEASES.keySet().removeIf(release -> release.server() == server);
    }
    @SubscribeEvent public static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        Pending pending = PENDING.get(event.getEntity().getUUID());
        if (pending != null && pending.level() == event.getLevel() && pending.matches(event.getEntity())) freeze(event.getEntity());
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var server = event.getServer();
        for (Pending pending : PENDING.values()) {
            if (pending.level().getServer() != server) continue;
            Entity entity = pending.level().getEntity(pending.uuid());
            if (entity != null && pending.matches(entity)) freeze(entity);
        }
        for (var entry : List.copyOf(RELEASE_RETRIES.entrySet())) {
            Release key = entry.getKey();
            if (key.server() != server || server.getTickCount() - entry.getValue() < 0) continue;
            RELEASE_RETRIES.put(key, server.getTickCount() + RELEASE_RETRY_TICKS);
            try {
                release(server, AxiomJournal.open(server), key.id(), key.transaction());
            } catch (IOException | RuntimeException error) {
                RELEASE_RETRIES.put(key, server.getTickCount() + RELEASE_ERROR_RETRY_TICKS);
                PrestigeMod.LOGGER.warn("Inheritance release {} remains pending", key.id(), error);
            }
        }
    }
}
