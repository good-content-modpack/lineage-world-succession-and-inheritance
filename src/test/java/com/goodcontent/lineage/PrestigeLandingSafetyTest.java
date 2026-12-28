package com.goodcontent.lineage;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrestigeLandingSafetyTest {
    @Test void entireStandingBodyMustFitTheBorder() {
        var body = PrestigeCoordinator.landingBody(new BlockPos(1, 64, 2));
        assertEquals(64, body.minY);
        assertEquals(65.8, body.maxY);
        assertTrue(PrestigeCoordinator.insideLandingBorder(body, 1, 2, 2, 3));
        assertFalse(PrestigeCoordinator.insideLandingBorder(body, 1.3, 2, 2, 3));
        assertFalse(PrestigeCoordinator.insideLandingBorder(body, 1, 2, 2, 2.7));
    }

    @Test void rejectsWetOrDamagingMaterialWithoutRequiringAirForEverySafeBlock() {
        SharedConstants.tryDetectVersion();
        try { Bootstrap.bootStrap(); }
        catch (ExceptionInInitializerError error) {
            // The fixture only needs registered vanilla blocks, not Forge event transformation.
            boolean untransformedEvent = java.util.stream.Stream.iterate((Throwable) error,
                            java.util.Objects::nonNull, Throwable::getCause)
                    .anyMatch(cause -> cause instanceof NoSuchMethodException
                            && cause.getMessage() != null && cause.getMessage().startsWith("net.minecraftforge.network.NetworkEvent"));
            if (!untransformedEvent) throw error;
        }
        for (var hazard : java.util.List.of(Blocks.WATER, Blocks.LAVA, Blocks.MAGMA_BLOCK, Blocks.CACTUS,
                Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.POWDER_SNOW, Blocks.SWEET_BERRY_BUSH,
                Blocks.POINTED_DRIPSTONE, Blocks.WITHER_ROSE, Blocks.FIRE, Blocks.SOUL_FIRE)) {
            assertFalse(PrestigeCoordinator.safeLandingMaterial(hazard.defaultBlockState()), hazard::toString);
        }
        assertTrue(PrestigeCoordinator.safeLandingMaterial(Blocks.AIR.defaultBlockState()));
        assertTrue(PrestigeCoordinator.safeLandingMaterial(Blocks.GRASS_BLOCK.defaultBlockState()));
    }
}
