package com.goodcontent.lineage.worldshaping.world;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CommunalArchiveBooksTest {
    @BeforeAll static void initializeMappedRegistry() {
        net.minecraft.SharedConstants.tryDetectVersion();
        try { net.minecraft.server.Bootstrap.bootStrap(); }
        catch (ExceptionInInitializerError failure) {
            if (java.util.stream.Stream.iterate((Throwable) failure, java.util.Objects::nonNull, Throwable::getCause)
                    .noneMatch(cause -> cause instanceof NoSuchMethodException && cause.getMessage() != null
                            && cause.getMessage().startsWith("net.minecraftforge.network.NetworkEvent"))) throw failure;
        }
    }

    @Test void unchangedBookPreservesItsTrailingPagesDuringOtherEdits() {
        assertEquals("Text\n\n\n", ArchiveText.editedBook("Text\n\n\n", new String[]{"Text", "", "", ""}));
        assertEquals("\n\n\n", ArchiveText.editedBook("\n\n\n", new String[]{"", "", "", ""}));
        assertEquals("Amended\n\n\n", ArchiveText.editedBook("Text\n\n\n", new String[]{"Amended", "", "", ""}));
        assertEquals("", ArchiveText.editedBook("Text\n\n\n", new String[]{"", "", "", ""}));
    }

    @Test void plaqueOnlyAndSparsePlansNeverIssueBooksInOmittedSlots() {
        var config = new CompoundTag();
        config.putString("plaque", "Welcome");
        for (ItemStack slot : CommunalArchive.plannedBooks(config)) assertTrue(slot.isEmpty());
        config.putString("book2", "Story\n\n");
        config.putString("book4", "");
        ItemStack[] planned = CommunalArchive.plannedBooks(config);
        assertTrue(planned[0].isEmpty());
        assertTrue(planned[2].isEmpty());
        assertTrue(planned[3].isEmpty());
        assertEquals(3, planned[1].getTag().getList("pages", Tag.TAG_STRING).size());
        assertTrue(CommunalArchive.compatibleSlot(1, planned[1], planned[1].copy(), true));
        assertFalse(CommunalArchive.compatibleSlot(1, planned[1], new ItemStack(Items.DIRT), true));
    }

    @Test void onlyExactPreviousBlankBookIsToleratedAtItsPinnedSlot() {
        var blank = new ItemStack(Items.WRITTEN_BOOK);
        CompoundTag tag = blank.getOrCreateTag();
        tag.putString("title", "Communal Archive 1");
        tag.putString("author", "The previous generation");
        tag.putBoolean("resolved", true);
        ListTag pages = new ListTag();
        pages.add(StringTag.valueOf(Component.Serializer.toJson(Component.empty())));
        tag.put("pages", pages);
        assertTrue(CommunalArchive.compatibleSlot(0, ItemStack.EMPTY, blank, true));
        assertFalse(CommunalArchive.compatibleSlot(0, ItemStack.EMPTY, blank, false));
        assertFalse(CommunalArchive.compatibleSlot(1, ItemStack.EMPTY, blank, true));
        blank.getTag().putString("title", "Player's book");
        assertFalse(CommunalArchive.compatibleSlot(0, ItemStack.EMPTY, blank, true));
    }
}
