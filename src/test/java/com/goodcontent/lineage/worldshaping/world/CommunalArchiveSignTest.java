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

    @Test void onlyCompleteVersionedOrVerifiedLegacyArchiveSitesCanBeReplayed() {
        var origin = new net.minecraft.core.BlockPos(12, 68, -22);
        var journal = new net.minecraft.nbt.CompoundTag();
        assertNull(CommunalArchive.readSite(journal));
        journal.putString("archiveOrigin", "unproved");
        assertThrows(IllegalStateException.class, () -> CommunalArchive.readSite(journal));
        journal.putLong("archiveOrigin", origin.asLong());
        assertEquals(origin, CommunalArchive.readSite(journal).origin());
        assertArrayEquals(new int[4], CommunalArchive.readSite(journal).legs());
        journal.putInt("archiveSupportVersion", 2);
        assertThrows(IllegalStateException.class, () -> CommunalArchive.readSite(journal));
        journal.putInt("archiveSupportVersion", 1);
        for (int i = 0; i < 3; i++) journal.putInt("archiveLeg" + i, i);
        assertThrows(IllegalStateException.class, () -> CommunalArchive.readSite(journal));
        journal.putLong("archiveLeg3", 3);
        assertThrows(IllegalStateException.class, () -> CommunalArchive.readSite(journal));
        journal.putInt("archiveLeg3", 3);
        assertArrayEquals(new int[]{0, 1, 2, 3}, CommunalArchive.readSite(journal).legs());
        journal.remove("archiveSupportVersion");
        assertThrows(IllegalStateException.class, () -> CommunalArchive.readSite(journal));
    }

    @Test void defaultPlaqueFitsAndWideTextRemainsReadableInAnOverflowBook() {
        String text = com.goodcontent.lineage.worldshaping.AxiomConfiguration.defaults("communal_archive").get("plaque");
        var normal = ArchiveText.plaqueDisplay(text);
        assertEquals(4, normal.rows().size());
        assertTrue(normal.rows().stream().allMatch(row -> ArchiveText.displayWidth(row) <= 90));
        assertEquals(text, String.join(" ", normal.rows()).strip());
        assertTrue(normal.overflowPages().isEmpty());
        String wide = "幅".repeat(256);
        var longPlaque = ArchiveText.plaqueDisplay(wide);
        assertEquals("Archive book", longPlaque.rows().get(3));
        assertTrue(longPlaque.rows().stream().allMatch(row -> ArchiveText.displayWidth(row) <= 90));
        assertEquals(wide, String.join("", longPlaque.overflowPages()).replace("\n", ""));
        assertTrue(longPlaque.overflowPages().stream().allMatch(page -> page.lines().count() <= 12));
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
