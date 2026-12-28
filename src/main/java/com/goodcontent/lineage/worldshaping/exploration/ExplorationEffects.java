package com.goodcontent.lineage.worldshaping.exploration;

import com.goodcontent.lineage.worldshaping.WorldAxiomService;
import com.mojang.datafixers.util.Pair;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.registries.ForgeRegistries;

/** Server-authoritative exploration. Request NBT selects an ID only; no client coordinates are read. */
public final class ExplorationEffects {
    private static boolean registered;
    private static final Map<MinecraftServer, Runtime> RUNTIMES = new java.util.concurrent.ConcurrentHashMap<>();
    private record EntryLocation(ResourceKey<Level> dimension, BlockPos position) {}
    private record MapSearch(ServerPlayer owner, ServerLevel level, String id, long deadline,
                             BoundedStructureSearch.Cursor<Pair<BlockPos, Holder<Structure>>> cursor) {}
    private static final class Runtime {
        final Map<UUID, EntryLocation> lastEntryChecks = new HashMap<>();
        final LinkedHashMap<UUID, Survey> surveys = new LinkedHashMap<>();
        final LinkedHashMap<UUID, MapSearch> maps = new LinkedHashMap<>();
        final ExplorationAdmission.Deadlines<UUID> nextSurvey = new ExplorationAdmission.Deadlines<>(40);
        final ExplorationAdmission.Deadlines<UUID> nextMap = new ExplorationAdmission.Deadlines<>(200);
    }
    private static Runtime runtime(MinecraftServer server) { return RUNTIMES.computeIfAbsent(server, ignored -> new Runtime()); }
    private static final Map<String, Set<String>> FONT_MARKETS = Map.of(
            "renewal", Set.of("aether", "bumblezone"), "control", Set.of("nether"),
            "impact", Set.of("nether"), "work", Set.of("ratlantis"), "endurance", Set.of("ratlantis"),
            "mobility", Set.of("aether"), "robustness", Set.of("bumblezone", "ratlantis"), "tempo", Set.of("bumblezone"));
    private ExplorationEffects() {}
    public static synchronized void register() {
        if (registered) return;
        registered = true;
        MinecraftForge.EVENT_BUS.addListener(ExplorationEffects::tick);
        MinecraftForge.EVENT_BUS.addListener(ExplorationEffects::serverTick);
        MinecraftForge.EVENT_BUS.addListener(ExplorationEffects::logout);
        MinecraftForge.EVENT_BUS.addListener(ExplorationEffects::stopped);
    }
    public static CompoundTag discoveries(MinecraftServer server) { return ExplorationDiscoveries.get(server).export(); }
    public static String forecast(MinecraftServer server) {
        if (!WorldAxiomService.has(server, "celestial_almanac")) return "";
        try { return ExplorationNative.forecast(server); }
        catch (LinkageError failure) { return "Moon calendar unavailable"; }
    }
    public static void claim(ServerPlayer player, String id, CompoundTag request) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Exploration claim off server thread");
        if (!WorldAxiomService.has(player.server, id)) return;
        if (id.equals("cartographers_memory")) structureMap(player, "minecraft:" + request.getString("kind"));
        else if (id.equals("font_atlas")) fontMap(player, request.getString("currency").isEmpty() ? "renewal" : request.getString("currency"));
        else if (id.equals("prospectors_eye")) beginSurvey(player);
        else if (id.equals("celestial_almanac")) tell(player, forecast(player.server));
    }
    private static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        Runtime work = runtime(player.server);
        ExplorationDiscoveries discoveries = ExplorationDiscoveries.get(player.server);
        if (!discoveries.complete()) {
            EntryLocation current = new EntryLocation(player.level().dimension(), player.blockPosition());
            if (!current.equals(work.lastEntryChecks.get(player.getUUID())) && recordEntry(player, discoveries))
                work.lastEntryChecks.put(player.getUUID(), current);
        } else if (!work.lastEntryChecks.isEmpty()) work.lastEntryChecks.clear();
        if (!usingSpyglass(player)) work.surveys.remove(player.getUUID());
        else if (WorldAxiomService.has(player.server, "prospectors_eye")) beginSurvey(player);
    }
    private static boolean usingSpyglass(ServerPlayer player) {
        return player.isUsingItem() && player.getUseItem().is(Items.SPYGLASS);
    }
    private static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        Runtime work = RUNTIMES.get(server);
        if (work == null) return;
        long now = server.overworld().getGameTime();
        work.nextMap.expire(now); work.nextSurvey.expire(now);
        tickMapSearches(server, work, now);
        ExplorationAdmission.surveyTick(work.surveys, 2048, (id, survey, remaining) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || !usingSpyglass(player) || !player.level().dimension().equals(survey.dimension)
                    || player.blockPosition().distSqr(survey.origin) > 16
                    || !WorldAxiomService.has(server, "prospectors_eye")) return new ExplorationAdmission.Slice(0, true);
            boolean complete = survey.advance(player, remaining);
            return new ExplorationAdmission.Slice(survey.lastProbes, complete);
        });
    }
    static void recordEntry(ServerPlayer player) { recordEntry(player, ExplorationDiscoveries.get(player.server)); }
    private static boolean recordEntry(ServerPlayer player, ExplorationDiscoveries discoveries) {
        if (discoveries.complete()) return true;
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();
        // A structure reference or a nearby bounding box is not entry: require a containing native piece.
        var chunks = level.getChunkSource();
        var here = chunks.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (here == null) return false;
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        return discoveries.recordMissing(id -> {
            Structure structure = registry.get(new ResourceLocation(id));
            if (structure == null) return ExplorationDiscoveries.OptionalEntry.OUTSIDE;
            boolean unresolved = false;
            for (var references = here.getReferencesForStructure(structure).iterator(); references.hasNext(); ) {
                var origin = new net.minecraft.world.level.ChunkPos(references.nextLong());
                var loaded = chunks.getChunkNow(origin.x, origin.z);
                if (loaded == null) { unresolved = true; continue; }
                var start = loaded.getStartForStructure(structure);
                if (start != null && start.isValid()) for (var piece : start.getPieces()) {
                    if (piece.getBoundingBox().isInside(pos)) return ExplorationDiscoveries.OptionalEntry.INSIDE;
                }
            }
            return unresolved ? ExplorationDiscoveries.OptionalEntry.UNAVAILABLE : ExplorationDiscoveries.OptionalEntry.OUTSIDE;
        });
    }
    private static boolean mapAdmission(ServerPlayer player) {
        long now = player.server.overworld().getGameTime();
        if (player.getInventory().getFreeSlot() < 0) { tell(player, "A free inventory slot is required."); return false; }
        var cooldown = runtime(player.server).nextMap;
        if (cooldown.admit(player.getUUID(), now)) return true;
        long remaining = cooldown.remaining(player.getUUID(), now);
        tell(player, "Survey on cooldown. Try again in " + ((remaining + 19) / 20) + "s.");
        return false;
    }
    private static void structureMap(ServerPlayer player, String id) {
        Set<String> inherited = ExplorationDiscoveries.readIds(WorldAxiomService.configuration(player.server, "cartographers_memory"));
        if (!inherited.contains(id) || !ExplorationDiscoveries.ALLOWED.contains(id)) { tell(player, "No inherited discovery for this structure."); return; }
        if (id.equals("minecraft:fortress") ? player.level().dimension() != Level.NETHER : player.level().dimension() != Level.OVERWORLD) {
            tell(player, "Visit the structure's native dimension first."); return;
        }
        Runtime work = runtime(player.server);
        if (work.maps.containsKey(player.getUUID())) { tell(player, "Your survey is still in progress."); return; }
        if (work.maps.size() >= 8) { tell(player, "Survey queue is busy. Try again shortly."); return; }
        if (!hasMapMaterials(player) || !mapAdmission(player)) return;
        ServerLevel level = player.serverLevel();
        Holder<Structure> structure = level.registryAccess().registryOrThrow(Registries.STRUCTURE)
                .getHolderOrThrow(ResourceKey.create(Registries.STRUCTURE, new ResourceLocation(id)));
        BlockPos origin = player.blockPosition();
        BoundedStructureSearch.Cursor<Pair<BlockPos, Holder<Structure>>> cursor;
        try { cursor = BoundedStructureSearch.begin(level, structure, origin); }
        catch (IllegalStateException unsupported) { tell(player, unsupported.getMessage() + "; no materials consumed."); return; }
        if (cursor == null) { tell(player, "No matching structure within 64 chunks. No materials consumed."); return; }
        work.maps.put(player.getUUID(), new MapSearch(player, level, id,
                player.server.overworld().getGameTime() + 600L, cursor));
        tell(player, "Inherited survey queued; no materials consumed yet.");
    }

    private static boolean hasMapMaterials(ServerPlayer player) {
        return has(player, Items.PAPER, 8) && has(player, Items.COMPASS, 1);
    }

    private static void tickMapSearches(MinecraftServer server, Runtime work, long now) {
        ExplorationAdmission.surveyTick(work.maps, 2, (id, job, ignored) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != job.owner()) return new ExplorationAdmission.Slice(0, true);
            boolean cancelled = player.serverLevel() != job.level() || now >= job.deadline() ||
                    !WorldAxiomService.has(server, "cartographers_memory") ||
                    !ExplorationDiscoveries.readIds(WorldAxiomService.configuration(server, "cartographers_memory")).contains(job.id());
            if (cancelled) {
                tell(player, "Inherited survey interrupted; no materials consumed.");
                return new ExplorationAdmission.Slice(0, true);
            }
            try {
                job.cursor().step(128, 1); // At most 256 placement tests and two native locates globally per tick.
            } catch (RuntimeException failed) {
                com.mojang.logging.LogUtils.getLogger().warn("Inherited survey failed for {}", job.id(), failed);
                tell(player, "Inherited survey could not finish; no materials consumed.");
                return new ExplorationAdmission.Slice(1, true);
            }
            if (!job.cursor().complete()) return new ExplorationAdmission.Slice(1, false);
            var found = job.cursor().result();
            if (found == null) tell(player, "No matching structure within 64 chunks. No materials consumed.");
            else if (!hasMapMaterials(player) || player.getInventory().getFreeSlot() < 0)
                tell(player, "Survey finished, but a free slot, 8 paper and a compass are required. No materials consumed.");
            else {
                ItemStack map = MapItem.create(job.level(), found.getFirst().getX(), found.getFirst().getZ(), (byte) 2, true, true);
                MapItemSavedData.addTargetDecoration(map, found.getFirst(), "+", MapDecoration.Type.TARGET_X);
                map.setHoverName(Component.literal("Inherited survey: " + job.id()));
                deliver(player, map, new ItemStack(Items.PAPER, 8), new ItemStack(Items.COMPASS));
            }
            return new ExplorationAdmission.Slice(1, true);
        });
    }
    private static void fontMap(ServerPlayer player, String currency) {
        Set<String> allowed = FONT_MARKETS.get(currency);
        if (allowed == null) { tell(player, "Select an authored spirit market currency."); return; }
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation("spirit_shard_trading", currency + "_spirit"));
        if (item == null || item == Items.AIR || !has(player, item, 8) || !mapAdmission(player)) return;
        try {
            MerchantOffer offer = ExplorationNative.fontOffer(player.serverLevel(), player.blockPosition(), item, allowed);
            if (offer == null) { tell(player, "No indexed natural Font available. No payment consumed."); return; }
            // Use the owner's authored price and map verbatim, never synthesize a destination.
            deliver(player, offer.getResult().copy(), offer.getBaseCostA(), offer.getCostB());
        } catch (LinkageError failure) { tell(player, "Font atlas API unavailable; no payment consumed."); }
    }
    private static boolean has(ServerPlayer player, Item item, int count) {
        return player.getInventory().items.stream().filter(s -> s.is(item) && !s.hasTag()).mapToInt(ItemStack::getCount).sum() >= count;
    }
    private static void take(ServerPlayer player, ItemStack price) {
        int remaining = price.getCount();
        for (ItemStack stack : player.getInventory().items) if (stack.is(price.getItem()) && !stack.hasTag()) {
            int n = Math.min(remaining, stack.getCount()); stack.shrink(n); remaining -= n;
            if (remaining == 0) break;
        }
    }
    private static void deliver(ServerPlayer player, ItemStack result, ItemStack a, ItemStack b) {
        if (!has(player, a.getItem(), a.getCount()) || (!b.isEmpty() && !has(player, b.getItem(), b.getCount()))) return;
        // Everything runs on the server thread. Admission reserved an empty slot; do not drop failure outputs.
        if (!player.getInventory().add(result)) return;
        take(player, a); if (!b.isEmpty()) take(player, b);
        player.getInventory().setChanged(); player.inventoryMenu.broadcastChanges();
    }
    private static void beginSurvey(ServerPlayer player) {
        if (!usingSpyglass(player)) return;
        Runtime work = runtime(player.server);
        long now = player.server.overworld().getGameTime(); UUID id = player.getUUID();
        if (work.surveys.containsKey(id) || !work.nextSurvey.admit(id, now)) return;
        try { work.surveys.put(id, new Survey(player, ExplorationNative.surfaceSamples())); }
        catch (LinkageError failure) { tell(player, "Native surface sample registry unavailable."); }
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Runtime work = RUNTIMES.get(player.server);
        if (work == null) return;
        work.surveys.remove(player.getUUID());
        work.maps.remove(player.getUUID());
        work.lastEntryChecks.remove(player.getUUID());
        // Keep unexpired admission deadlines for the same account across connections.
    }
    private static void stopped(ServerStoppedEvent event) { RUNTIMES.remove(event.getServer()); }
    private static void tell(ServerPlayer player, String text) { player.sendSystemMessage(Component.literal(text)); }
    private static final class Survey {
        final BlockPos origin; final ResourceKey<Level> dimension; final Set<Block> samples;
        int cursor, matches, lastProbes; final List<String> visible = new ArrayList<>();
        Survey(ServerPlayer player, Set<Block> samples) { origin = player.blockPosition(); dimension = player.level().dimension(); this.samples = samples; }
        boolean advance(ServerPlayer player, int budget) {
            ServerLevel level = player.serverLevel(); lastProbes = 0;
            while (cursor < 33 * 33 * 9 && lastProbes < budget) {
                lastProbes++;
                int n = cursor++, dx = n % 33 - 16, dz = n / 33 % 33 - 16, dy = n / (33 * 33) - 4;
                if (dx * dx + dz * dz > 256) continue;
                BlockPos pos = origin.offset(dx, dy, dz);
                if (!ExplorationAdmission.inSurfaceRange(player.blockPosition(), pos)) continue;
                if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
                Block sample = level.getBlockState(pos).getBlock();
                if (!samples.contains(sample)) continue;
                // Native collision clipping, but all shape/neighbour reads go through a loaded-only budgeted view.
                LoadedSurveyView view = new LoadedSurveyView(level, budget - lastProbes);
                BlockHitResult hit = view.clip(new ClipContext(player.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                lastProbes += view.reads;
                if (view.exhausted) { cursor--; return false; } // retry this candidate next tick, never reveal on exhaustion
                if (view.unknown || (hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(pos))) continue;
                matches++;
                if (visible.size() < 16) visible.add(sample.getName().getString() + " at " + pos.toShortString());
            }
            if (cursor < 33 * 33 * 9) return false;
            tell(player, "Surface survey: " + matches + " visible native samples (loaded chunks only). " + String.join("; ", visible));
            return true;
        }
    }
}
