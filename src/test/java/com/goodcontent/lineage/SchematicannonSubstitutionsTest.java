package com.goodcontent.lineage;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SchematicannonSubstitutionsTest {
    @BeforeAll static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion();
        try {
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ExceptionInInitializerError error) {
            boolean expectedForgeHarnessFailure = java.util.stream.Stream.iterate((Throwable) error,
                            java.util.Objects::nonNull, Throwable::getCause)
                    .anyMatch(cause -> cause instanceof NoSuchMethodException
                            && cause.getMessage() != null && cause.getMessage().startsWith("net.minecraftforge.network.NetworkEvent"));
            if (!expectedForgeHarnessFailure) throw error;
        }
    }

    @Test void replacementPreservesCompatibleStateProperties() {
        var source = Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.WEST)
                .setValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP)
                .setValue(BlockStateProperties.WATERLOGGED, true);
        var replacement = SchematicannonSubstitutions.replacementState(source, Blocks.COBBLESTONE_STAIRS);
        assertEquals(Blocks.COBBLESTONE_STAIRS, replacement.getBlock());
        assertEquals(net.minecraft.core.Direction.WEST, replacement.getValue(BlockStateProperties.HORIZONTAL_FACING));
        assertEquals(net.minecraft.world.level.block.state.properties.Half.TOP, replacement.getValue(BlockStateProperties.HALF));
        assertTrue(replacement.getValue(BlockStateProperties.WATERLOGGED));
    }

    @Test void validationRejectsSelfCyclesAndBlockEntities() {
        ResourceLocation stone = BuiltInRegistries.BLOCK.getKey(Blocks.STONE);
        ResourceLocation dirt = BuiltInRegistries.BLOCK.getKey(Blocks.DIRT);
        ResourceLocation chest = BuiltInRegistries.BLOCK.getKey(Blocks.CHEST);
        assertThrows(IllegalArgumentException.class,
                () -> SchematicannonSubstitutions.validateRule(stone, stone, java.util.Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> SchematicannonSubstitutions.validateRule(stone, chest, java.util.Map.of()));
        LinkedHashMap<ResourceLocation, ResourceLocation> existing = new LinkedHashMap<>();
        existing.put(dirt, stone);
        assertThrows(IllegalArgumentException.class,
                () -> SchematicannonSubstitutions.validateRule(stone, dirt, existing));
    }

    @Test void sameTargetFromAnotherPlayerDoesNotReplaceProvenanceOrSignalChange() {
        ResourceLocation stone = BuiltInRegistries.BLOCK.getKey(Blocks.STONE);
        ResourceLocation dirt = BuiltInRegistries.BLOCK.getKey(Blocks.DIRT);
        var rules = new LinkedHashMap<ResourceLocation, SchematicannonRuleSnapshot.Rule>();
        var first = new java.util.UUID(1, 1);
        var second = new java.util.UUID(2, 2);
        assertTrue(SchematicannonRuleSnapshot.setMapping(rules, stone, dirt, first));
        var snapshot = SchematicannonRuleSnapshot.encode(rules);
        assertFalse(SchematicannonRuleSnapshot.setMapping(rules, stone, dirt, second));
        assertEquals(first, rules.get(stone).author());
        assertEquals(snapshot, SchematicannonRuleSnapshot.encode(rules));
    }

    @Test void sharedFallbackSurplusNeverPromisesAReservationToEitherPrintOrder() {
        var target = Blocks.COBBLESTONE.defaultBlockState();
        var cost = SchematicannonSubstitutions.simpleRequirement(com.simibubi.create.content.schematics.requirement.ItemRequirement.of(target, null));
        var first = Blocks.ANDESITE.defaultBlockState();
        var second = Blocks.DIORITE.defaultBlockState();
        for (var order : List.of(List.of(first, second), List.of(second, first))) {
            var supply = new net.minecraftforge.items.ItemStackHandler(1);
            supply.setStackInSlot(0, new net.minecraft.world.item.ItemStack(Blocks.COBBLESTONE));
            var estimate = SchematicannonSubstitutions.fallbackUpperBound(1, 1);
            assertEquals(1, estimate.sharedPool()); assertEquals(1, estimate.maximumCover());
            assertTrue(SchematicannonSubstitutions.eligible(order.get(0)) && SchematicannonSubstitutions.eligible(order.get(1)));
            assertTrue(SchematicannonSubstitutions.canPay(List.of(supply), cost, 0));
            assertFalse(SchematicannonSubstitutions.canPay(List.of(supply), cost, 1));
            supply.extractItem(0, 1, false);
            assertFalse(SchematicannonSubstitutions.canPay(List.of(supply), cost, 0), "second print has no reservation");
        }
    }

    @Test void lateEligibleChecklistRowsAreNotDroppedByIneligibleInputCount() {
        var ranks = java.util.stream.IntStream.range(0, 600).map(i -> 599 - i).boxed().toList();
        var rows = SchematicannonSubstitutions.boundedRows(ranks, i -> String.format(java.util.Locale.ROOT, "%04d", i),
                i -> i >= 300 ? i : null);
        assertEquals(256, rows.size());
        assertEquals(300, rows.get(0));
        assertEquals(555, rows.get(255));
    }

    @Test void sharedItemDemandIsOnlyAnUpperBoundForMixedWetAndDryStates() {
        var dry = Blocks.OAK_STAIRS.defaultBlockState();
        var wet = dry.setValue(BlockStateProperties.WATERLOGGED, true);
        assertEquals(dry.getBlock().asItem(), wet.getBlock().asItem());
        assertTrue(SchematicannonSubstitutions.eligible(dry));
        assertFalse(SchematicannonSubstitutions.eligible(wet));
        var itemOnly = SchematicannonSubstitutions.fallbackUpperBound(2, 2);
        assertEquals(2, itemOnly.maximumCover());
        assertEquals(1, List.of(dry, wet).stream().filter(SchematicannonSubstitutions::eligible).count());
    }

    @Test void oneFallbackItemPaysOnlyWithNoNativeReserveAndOnlyForTheExactOriginalPosition() {
        var source = Blocks.STONE.defaultBlockState();
        var replacement = Blocks.COBBLESTONE.defaultBlockState();
        var charge = SchematicannonSubstitutions.simpleRequirement(com.simibubi.create.content.schematics.requirement.ItemRequirement.of(replacement, null));
        var inventory = new net.minecraftforge.items.ItemStackHandler(1);
        inventory.setStackInSlot(0, new net.minecraft.world.item.ItemStack(Blocks.COBBLESTONE));
        assertTrue(SchematicannonSubstitutions.canPay(List.of(inventory), charge, 0));
        assertFalse(SchematicannonSubstitutions.canPay(List.of(inventory), charge, 1));
        assertEquals(1, inventory.getStackInSlot(0).getCount(), "availability checks are simulations");
        var pos = new net.minecraft.core.BlockPos(1, 2, 3);
        var attempt = new SchematicannonSubstitutions.Attempt(pos, source, replacement, new ResourceLocation("minecraft:stone"),
                new ResourceLocation("minecraft:cobblestone"), charge, null);
        assertTrue(attempt.matches(pos, source));
        assertFalse(attempt.matches(pos.above(), source));
        assertFalse(attempt.matches(pos, replacement));
        inventory.extractItem(0, 1, false);
        assertTrue(inventory.getStackInSlot(0).isEmpty());
        assertEquals(Blocks.STONE.defaultBlockState(), attempt.original(), "paid replacement still must not mutate the source");
    }

    @Test void ruleRoundTripKeepsAnAuthorsExactMappingAndRejectsInvalidDuplicateAndCyclicSnapshots() {
        var stone = new ResourceLocation("minecraft:stone");
        var dirt = new ResourceLocation("minecraft:dirt");
        var author = java.util.UUID.randomUUID();
        var rules = Map.of(stone, new SchematicannonRuleSnapshot.Rule(dirt, author));
        var valid = SchematicannonRuleSnapshot.encode(rules);
        assertEquals(rules, SchematicannonRuleSnapshot.decode(valid));
        var duplicate = valid.copy();
        duplicate.add(SchematicannonRuleSnapshot.encode(Map.of(stone, new SchematicannonRuleSnapshot.Rule(dirt, null))).get(0));
        var unchanged = duplicate.copy();
        assertThrows(IllegalArgumentException.class, () -> SchematicannonRuleSnapshot.decode(duplicate));
        assertEquals(unchanged, duplicate);
        assertThrows(IllegalArgumentException.class, () -> SchematicannonRuleSnapshot.decode(SchematicannonRuleSnapshot.encode(Map.of(
                stone, new SchematicannonRuleSnapshot.Rule(dirt, author), dirt, new SchematicannonRuleSnapshot.Rule(stone, null)))));
    }

    @Test void panelBoundsCoverBackgroundAndMenuIdentityCannotFollowAStaleHolder() {
        var first = new net.minecraft.core.BlockPos(10, 64, 10);
        assertTrue(SchematicannonPanelScope.matches(5, first, 5, first));
        assertFalse(SchematicannonPanelScope.matches(6, first, 5, first));
        assertFalse(SchematicannonPanelScope.matches(5, first.east(), 5, first));
        assertTrue(SchematicannonPanelScope.contains(20, 30, 20, 30));
        assertTrue(SchematicannonPanelScope.contains(20, 30, 215.9, 199.9));
        assertFalse(SchematicannonPanelScope.contains(20, 30, 216, 100));
        assertFalse(SchematicannonPanelScope.contains(20, 30, 30, 200));
    }

    @Test void previewCoverageReflectsCurrentInventory() {
        assertEquals(1, SchematicannonSubstitutions.fallbackUpperBound(1, 1).maximumCover());
        assertEquals(0, SchematicannonSubstitutions.fallbackUpperBound(1, 0).maximumCover());
    }

    @Test void narrowPanelsRemainReachableAndAutomaticSelectionRevealsSeventhRow() {
        for (int width : new int[]{320, 480}) {
            var hidden = SchematicannonPanelScope.location(width, 180, (width - 200) / 2, 10, false);
            assertTrue(hidden.overlay()); assertFalse(hidden.panelVisible());
            assertTrue(hidden.onToggle(hidden.toggleX(), hidden.toggleY()));
            var expanded = SchematicannonPanelScope.location(width, 180, (width - 200) / 2, 10, true);
            assertTrue(expanded.panelVisible());
            assertTrue(expanded.x() >= 0 && expanded.x() + SchematicannonPanelScope.WIDTH <= width);
            assertTrue(expanded.y() >= 0 && expanded.y() + SchematicannonPanelScope.HEIGHT <= 180);
            assertTrue(SchematicannonPanelScope.contains(expanded.x(), expanded.y(), expanded.x() + 5, expanded.y() + 146));
        }
        assertFalse(SchematicannonPanelScope.location(640, 360, 220, 70, false).overlay());
        var rows = java.util.stream.IntStream.range(0, 8).mapToObj(i -> new SchematicannonSubstitutions.Row(
                new ResourceLocation("fixture:source_" + i), 1000, 0,
                i == 6 ? new ResourceLocation("fixture:target") : null, 0, 1000, 0, 1000)).toList();
        int selected = SchematicannonSubstitutionClient.preferredRow(rows);
        assertEquals(6, selected);
        assertEquals(1, SchematicannonPanelScope.revealRow(0, selected, rows.size()));
        assertEquals(0, SchematicannonPanelScope.revealRow(2, 0, 8));
        assertEquals("1k", SchematicannonPanelScope.compactCount(1000));
        assertEquals("2b", SchematicannonPanelScope.compactCount(Integer.MAX_VALUE));
    }
}
