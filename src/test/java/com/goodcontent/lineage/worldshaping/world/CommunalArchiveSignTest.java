package com.goodcontent.lineage.worldshaping.world;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.SignText;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CommunalArchiveSignTest {
    @BeforeAll static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion();
        try {
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ExceptionInInitializerError error) {
            // Same post-registry, untransformed Forge event limitation as the schematic tests.
            boolean expectedForgeHarnessFailure = java.util.stream.Stream.iterate((Throwable) error,
                            java.util.Objects::nonNull, Throwable::getCause)
                    .anyMatch(cause -> cause instanceof NoSuchMethodException
                            && cause.getMessage() != null && cause.getMessage().startsWith("net.minecraftforge.network.NetworkEvent"));
            if (!expectedForgeHarnessFailure) throw error;
        }
    }

    @Test void onlyDefaultBlankOrExactArchiveSignCanBeReplayed() {
        var blank = new SignText();
        var plaque = blank.setMessage(0, Component.literal("The previous generation remembers."));
        var other = blank.setMessage(0, Component.literal("Personal sign"));
        assertTrue(CommunalArchive.canWritePlaque(blank, blank, false, plaque));
        assertTrue(CommunalArchive.canWritePlaque(plaque, blank, false, plaque));
        assertTrue(CommunalArchive.canWritePlaque(plaque, blank, true, plaque));
        assertFalse(CommunalArchive.canWritePlaque(other, blank, false, plaque));
        assertFalse(CommunalArchive.canWritePlaque(plaque, other, true, plaque));
        assertFalse(CommunalArchive.canWritePlaque(blank, blank, true, plaque));
        assertFalse(CommunalArchive.canWritePlaque(blank.setColor(DyeColor.RED), blank, false, plaque));
        assertFalse(CommunalArchive.canWritePlaque(blank.setHasGlowingText(true), blank, false, plaque));
        var otherFiltered = blank.setMessage(0, plaque.getMessage(0, false), Component.literal("Different filtered text"));
        assertFalse(CommunalArchive.canWritePlaque(otherFiltered, blank, false, plaque));
    }
}
