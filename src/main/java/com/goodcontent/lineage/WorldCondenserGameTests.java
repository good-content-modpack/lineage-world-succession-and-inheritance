package com.goodcontent.lineage;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.goodcontent.lineage.PrestigeMod;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Unit;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.stream.IntStream;

@PrefixGameTestTemplate(false)
public final class WorldCondenserGameTests {
    private WorldCondenserGameTests() {}

    @GameTest(templateNamespace = PrestigeMod.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void successorSpawnIsExactAndRetained(final GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        BlockPos previousSpawn = level.getSharedSpawnPos();
        float previousAngle = level.getSharedSpawnAngle();
        int previousRadius = level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS);
        BlockPos target = helper.absolutePos(new BlockPos(2, 2, 2));
        try {
            PrestigeCoordinator.configureSuccessorSpawn(server, level, target);
            if (!level.getSharedSpawnPos().equals(target)
                    || level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS) != 0) {
                helper.fail("Successor landing did not become the exact zero-radius world spawn");
                return;
            }
        } finally {
            level.getChunkSource().removeRegionTicket(TicketType.START, new ChunkPos(target), 11, Unit.INSTANCE);
            level.setDefaultSpawnPos(previousSpawn, previousAngle);
            level.getChunkSource().addRegionTicket(TicketType.START, new ChunkPos(previousSpawn), 11, Unit.INSTANCE);
            level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(previousRadius, server);
        }
        helper.assertTrue(level.getSharedSpawnPos().equals(previousSpawn) && level.getSharedSpawnAngle() == previousAngle
                && level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS) == previousRadius,
                "Successor spawn fixture did not restore the original spawn, angle and radius");
        helper.succeed();
    }

    @GameTest(templateNamespace = PrestigeMod.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void condenserRequiresAnUnboundFontBase(final GameTestHelper helper) {
        BlockPos interfacePos = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockState interfaceState = PrestigeRegistry.WORLD_CONDENSER_INTERFACE.get().defaultBlockState()
                .setValue(WorldCondenserInterfaceBlock.FACING, Direction.NORTH);
        helper.getLevel().setBlockAndUpdate(interfacePos, interfaceState);
        if (!(helper.getLevel().getBlockEntity(interfacePos) instanceof WorldCondenserBlockEntity entity)) {
            helper.fail("World Condenser interface did not create its block entity");
            return;
        }
        if (WorldCondenserAssembly.valid(helper.getLevel(), interfacePos)) {
            helper.fail("World Condenser accepted an assembly with no unbound Font below it");
            return;
        }
        CompoundTag saved = entity.saveWithFullMetadata();
        if (saved.contains("Attuned")) {
            helper.fail("World Condenser retained obsolete attunement state");
            return;
        }
        if (!WorldCondenserInterfaceBlock.hasOperatorPermission(4)
                || WorldCondenserInterfaceBlock.hasOperatorPermission(3)) {
            helper.fail("World Condenser operator permission threshold is not level 4");
            return;
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = PrestigeMod.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void statePacketCodecIsBounded(final GameTestHelper helper) {
        List<String> biomes = IntStream.range(0, PrestigeLimits.MAX_BIOMES)
                .mapToObj(index -> "fixture:biome_" + index).toList();
        var packet = new PrestigeNetwork.StatePacket(PrestigeNetwork.ViewKind.RESET, "", "draft", "world",
                BlockPos.ZERO, 2, 1, List.of(biomes.get(0), biomes.get(1)), "Builder", true,
                PrestigeService.Recovery.NONE, biomes, List.of(), List.of("biome_selection"), 2, "", 3);
        FriendlyByteBuf roundTrip = new FriendlyByteBuf(Unpooled.buffer());
        try {
            PrestigeNetwork.StatePacket.encode(packet, roundTrip);
            if (!packet.equals(PrestigeNetwork.StatePacket.decode(roundTrip))) {
                helper.fail("World Condenser state packet failed a boundary round trip");
                return;
            }
        } finally {
            roundTrip.release();
        }

        FriendlyByteBuf oversized = new FriendlyByteBuf(Unpooled.buffer());
        try {
            oversized.writeEnum(PrestigeNetwork.ViewKind.RESET);
            oversized.writeUtf("", 256);
            oversized.writeUtf("draft", 64);
            oversized.writeUtf("world", 128);
            oversized.writeBlockPos(BlockPos.ZERO);
            oversized.writeLong(0);
            oversized.writeLong(0);
            oversized.writeVarInt(4);
            oversized.writeUtf("fixture:biome_1", 256);
            oversized.writeUtf("fixture:biome_2", 256);
            oversized.writeUtf("fixture:biome_3", 256);
            oversized.writeUtf("fixture:biome_4", 256);
            try {
                PrestigeNetwork.StatePacket.decode(oversized);
                helper.fail("World Condenser accepted an oversized state packet collection");
                return;
            } catch (IllegalArgumentException expected) {
                // Expected: reject before allocating the declared collection.
            }
        } finally {
            oversized.release();
        }
        var manifest = new PrestigeNetwork.SyncManifestPacket(List.of(new PrestigeNetwork.ClientEntry(
                "a".repeat(16) + "-builder", "Builder", "plan.nbt", 12, "a".repeat(64))));
        FriendlyByteBuf manifestRoundTrip = new FriendlyByteBuf(Unpooled.buffer());
        try {
            PrestigeNetwork.SyncManifestPacket.encode(manifest, manifestRoundTrip);
            if (!manifest.equals(PrestigeNetwork.SyncManifestPacket.decode(manifestRoundTrip))) {
                helper.fail("Schematic sync manifest failed a round trip"); return;
            }
        } finally { manifestRoundTrip.release(); }
        byte[] publicationBytes = new byte[]{0x1f, (byte) 0x8b, 1, 2, 3};
        var publication = new PrestigeNetwork.PublishPacket(BlockPos.ZERO, "plan.nbt", publicationBytes);
        FriendlyByteBuf publicationRoundTrip = new FriendlyByteBuf(Unpooled.buffer());
        try {
            PrestigeNetwork.PublishPacket.encode(publication, publicationRoundTrip);
            PrestigeNetwork.PublishPacket decoded = PrestigeNetwork.PublishPacket.decode(publicationRoundTrip);
            if (!publication.pos().equals(decoded.pos()) || !publication.name().equals(decoded.name())
                    || !java.util.Arrays.equals(publicationBytes, decoded.compressedNbt())) {
                helper.fail("Schematic publication packet failed a boundary round trip"); return;
            }
        } finally { publicationRoundTrip.release(); }
        helper.succeed();
    }

    @GameTest(templateNamespace = PrestigeMod.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void createSafeNbtIsPreservedWithoutUnknownPayloads(final GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockState state = AllBlocks.CREATIVE_MOTOR.getDefaultState();
        helper.getLevel().setBlockAndUpdate(pos, state);
        if (!(helper.getLevel().getBlockEntity(pos) instanceof CreativeMotorBlockEntity motor)) {
            helper.fail("Create creative motor did not provide its block entity");
            return;
        }
        motor.generatedSpeed.setValue(64);
        CompoundTag source = motor.saveWithFullMetadata();
        source.putString("Items", "must-not-cross");
        source.putLong("Energy", Long.MAX_VALUE);
        source.putString("PrestigeUnsafeMarker", "must-not-cross");
        CompoundTag safe = SchematicLibrary.safeBlockEntityNbt(helper.getLevel().getServer(), pos, state, source);
        if (safe == null || safe.contains("Items") || safe.contains("Energy") || safe.contains("PrestigeUnsafeMarker")) {
            helper.fail("Create-safe schematic NBT retained an unapproved payload");
            return;
        }
        if (safe.getAllKeys().size() <= 4) {
            helper.fail("Create-safe schematic NBT discarded all approved motor configuration");
            return;
        }
        helper.succeed();
    }

    @GameTest(templateNamespace = PrestigeMod.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void schematicannonSubstitutionRulesPersist(final GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.getLevel().setBlockAndUpdate(pos, AllBlocks.SCHEMATICANNON.getDefaultState());
        if (!(helper.getLevel().getBlockEntity(pos) instanceof SchematicannonBlockEntity cannon)) {
            helper.fail("Create Schematicannon did not create its block entity"); return;
        }
        var access = (SchematicannonSubstitutionAccess) cannon;
        var source = new ResourceLocation("minecraft", "stone");
        var target = new ResourceLocation("minecraft", "cobblestone");
        java.util.UUID owner = java.util.UUID.randomUUID();
        access.worldLifecycleManager$setSubstitution(source, target, owner);
        CompoundTag saved = cannon.getUpdateTag();
        access.worldLifecycleManager$clearSubstitutions();
        cannon.handleUpdateTag(saved);
        if (!owner.equals(access.worldLifecycleManager$author(source)) || !target.equals(access.worldLifecycleManager$substitutions().get(source))) {
            helper.fail("Schematicannon substitution rule did not survive NBT synchronization"); return;
        }
        helper.succeed();
    }
    public static final class SubstitutionProbe {
        private final net.minecraft.server.level.ServerLevel level;
        private final BlockPos position;
        int placed;
        SubstitutionProbe(net.minecraft.server.level.ServerLevel level, BlockPos position) { this.level = level; this.position = position; }
        @net.minecraftforge.eventbus.api.SubscribeEvent public void placed(com.goodcontent.lineage.api.event.SchematicSubstitutionEvent event) {
            if (event.level == level && event.position.equals(position)) placed++;
        }
    }
    @GameTest(templateNamespace=PrestigeMod.MOD_ID,template="empty",timeoutTicks=100)
    public static void substitutedFlightPersistsAndAwardsOnlyOnPlacement(GameTestHelper helper){
        var pos=helper.absolutePos(new BlockPos(2,2,2));
        var flight=new com.simibubi.create.content.schematics.cannon.LaunchedItem.ForBlockState(pos.above(),pos,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE),net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState(),null);
        var provenance=new CompoundTag();provenance.putUUID("owner",java.util.UUID.randomUUID());provenance.putUUID("operation",java.util.UUID.randomUUID());provenance.putString("source","minecraft:stone");provenance.putString("target","minecraft:cobblestone");
        ((SchematicSubstitutionFlight)flight).worldLifecycleManager$provenance(provenance);
        var restored=com.simibubi.create.content.schematics.cannon.LaunchedItem.fromNBT(flight.serializeNBT(),helper.getLevel().holderLookup(net.minecraft.core.registries.Registries.BLOCK));
        helper.assertTrue(((SchematicSubstitutionFlight)restored).worldLifecycleManager$provenance().equals(provenance),"Flight lost rule author on restart");
        var probe=new SubstitutionProbe(helper.getLevel(), pos);net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(probe);
        try {
            restored.ticksRemaining=2;restored.update(helper.getLevel());helper.assertTrue(probe.placed==0,"In-flight substitute was awarded before placement");
            restored.ticksRemaining=0;restored.update(helper.getLevel());helper.assertTrue(probe.placed==1,"Real substituted placement did not emit evidence");
            restored.update(helper.getLevel());helper.assertTrue(probe.placed==1,"Repeated flight update emitted duplicate evidence");
            for (String source : java.util.Arrays.asList(null, "Invalid Id!", "minecraft:cobblestone")) {
                helper.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                var bad = provenance.copy();
                if (source == null) bad.remove("source"); else bad.putString("source", source);
                var saved = flight.serializeNBT(); saved.put("WorldLifecycleSubstitution", bad);
                var retry = com.simibubi.create.content.schematics.cannon.LaunchedItem.fromNBT(saved,
                        helper.getLevel().holderLookup(net.minecraft.core.registries.Registries.BLOCK));
                helper.assertTrue(((SchematicSubstitutionFlight) retry).worldLifecycleManager$provenance().isEmpty(), "Invalid saved metadata was retained");
                retry.ticksRemaining = 0; retry.update(helper.getLevel());
                helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.COBBLESTONE), "Invalid metadata suppressed the underlying placement");
                helper.assertTrue(probe.placed == 1, "Invalid metadata emitted evidence");
            }
            var wet = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
            var fenceState = Blocks.OAK_FENCE.defaultBlockState().setValue(wet, true);
            var adjusted = new com.simibubi.create.content.schematics.cannon.LaunchedItem.ForBlockState(pos.above(), pos,
                    new net.minecraft.world.item.ItemStack(Blocks.OAK_FENCE), fenceState, null);
            var fenceEvidence = provenance.copy(); fenceEvidence.putString("source", "minecraft:birch_fence"); fenceEvidence.putString("target", "minecraft:oak_fence");
            ((SchematicSubstitutionFlight) adjusted).worldLifecycleManager$provenance(fenceEvidence);
            adjusted.ticksRemaining = 0; adjusted.update(helper.getLevel());
            var landed = helper.getLevel().getBlockState(pos);
            helper.assertTrue(landed.is(Blocks.OAK_FENCE) && !landed.getValue(wet), "Create did not normalize the placed state");
            helper.assertTrue(probe.placed == 2, "Property normalization suppressed evidence for the target block");
        } finally {net.minecraftforge.common.MinecraftForge.EVENT_BUS.unregister(probe);}
        helper.succeed();
    }

}
