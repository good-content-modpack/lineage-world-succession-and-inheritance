package com.goodcontent.lineage.worldshaping.world;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Bounded 9x9 open pavilion. No clearing, flattening, terrain replacement or inventory overwrite. */
final class CommunalArchive {
    private CommunalArchive() {}
    static void apply(ServerLevel level, BlockPos anchor, CompoundTag config, CompoundTag journal, WorldPolicyData data) {
        Site site = readSite(journal);
        boolean alreadyPlanned = site != null;
        String plaque = ArchiveText.plaque(config.getString("plaque"));
        var display = ArchiveText.plaqueDisplay(plaque);
        ItemStack[] books = plannedBooks(config);
        ItemStack plaqueBook = display.overflowPages().isEmpty() ? ItemStack.EMPTY
                : writtenBook("Archive Plaque", display.overflowPages());
        if (site == null) {
            site = findSite(level, anchor);
            // Flush the complete ownership plan BEFORE the first block write.
            journal.putLong("archiveOrigin", site.origin().asLong());
            journal.putInt("archiveSupportVersion", 1);
            for (int i = 0; i < 4; i++) journal.putInt("archiveLeg" + i, site.legs()[i]);
            data.setDirty();
            level.getDataStorage().save();
        }
        BlockPos origin = site.origin();
        Map<BlockPos, BlockState> plan = plan(site);
        // Whole-plan retry preflight: permit only air or the exact journal-owned intended block.
        for (Map.Entry<BlockPos, BlockState> e : plan.entrySet()) {
            if (!level.isInWorldBounds(e.getKey()) || !level.getWorldBorder().isWithinBounds(e.getKey())) {
                throw new IllegalStateException("Archive plan is outside world bounds at " + e.getKey());
            }
            BlockState existing = level.getBlockState(e.getKey());
            if (!existing.isAir() && !existing.equals(e.getValue()))
                throw new IllegalStateException("Archive plan obstructed at " + e.getKey());
        }
        BlockPos signPos = origin.offset(0, 1, -4);
        SignText expectedPlaque = plaqueSign(display.rows());
        var legacyRows = new java.util.ArrayList<String>();
        if (alreadyPlanned) for (int i = 0; i < 4; i++) {
            legacyRows.add(plaque.substring(Math.min(i * 64, plaque.length()), Math.min((i + 1) * 64, plaque.length())));
        }
        if (!level.getBlockState(signPos).isAir()) {
            if (!(level.getBlockEntity(signPos) instanceof SignBlockEntity sign)
                    || !(canWritePlaque(sign.getFrontText(), sign.getBackText(), sign.isWaxed(), expectedPlaque)
                        || alreadyPlanned && sameSignText(sign.getBackText(), new SignText())
                        && sameSignText(sign.getFrontText(), plaqueSign(legacyRows)))) {
                throw new IllegalStateException("Archive plaque contains unowned sign data at " + signPos);
            }
        }
        BlockPos chestPos = origin.offset(0, 1, 2);
        if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                ItemStack expected = slot < 4 ? books[slot] : slot == 4 ? plaqueBook : ItemStack.EMPTY;
                ItemStack found = chest.getItem(slot);
                if (!compatibleSlot(slot, expected, found, alreadyPlanned))
                    throw new IllegalStateException("Archive chest contains unowned inventory");
            }
        }
        for (Map.Entry<BlockPos, BlockState> e : plan.entrySet()) {
            if (level.getBlockState(e.getKey()).isAir() && !level.setBlock(e.getKey(), e.getValue(), 3))
                throw new IllegalStateException("Archive placement rejected at " + e.getKey());
        }
        if (!(level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest))
            throw new IllegalStateException("Archive chest missing");
        for (int i = 0; i < books.length; i++) if (!books[i].isEmpty() && chest.getItem(i).isEmpty()) chest.setItem(i, books[i]);
        if (!plaqueBook.isEmpty() && chest.getItem(4).isEmpty()) chest.setItem(4, plaqueBook);
        chest.setChanged();
        if (!(level.getBlockEntity(signPos) instanceof SignBlockEntity sign))
            throw new IllegalStateException("Archive plaque missing");
        sign.setText(expectedPlaque, true);
        sign.setWaxed(true);
        sign.setChanged();
        level.sendBlockUpdated(signPos, level.getBlockState(signPos), level.getBlockState(signPos), 3);
    }

    static ItemStack[] plannedBooks(CompoundTag config) {
        ItemStack[] books = new ItemStack[4];
        for (int slot = 0; slot < books.length; slot++) {
            String text = config.getString("book" + (slot + 1));
            books[slot] = text.isEmpty() ? ItemStack.EMPTY : writtenBook(slot, text);
        }
        return books;
    }

    static boolean compatibleSlot(int slot, ItemStack expected, ItemStack found, boolean alreadyPlanned) {
        return found.isEmpty() || ItemStack.matches(found, expected)
                // Preserve only the exact blank placeholder previously issued for an omitted slot
                // at this pinned site. It is neither overwritten nor re-created if absent.
                || alreadyPlanned && slot >= 0 && slot < 4 && expected.isEmpty() && ItemStack.matches(found, writtenBook(slot, ""));
    }

    private static ItemStack writtenBook(int slot, String text) {
        return writtenBook("Communal Archive " + (slot + 1), ArchiveText.pages(text));
    }

    private static ItemStack writtenBook(String title, java.util.List<String> textPages) {
        ItemStack stack = new ItemStack(Items.WRITTEN_BOOK);
        CompoundTag book = stack.getOrCreateTag();
        book.putString("title", title);
        book.putString("author", "The previous generation");
        book.putBoolean("resolved", true);
        ListTag pages = new ListTag();
        for (String page : textPages) pages.add(StringTag.valueOf(Component.Serializer.toJson(Component.literal(page))));
        book.put("pages", pages);
        return stack;
    }

    private static SignText plaqueSign(java.util.List<String> rows) {
        Component[] lines = rows.stream().map(Component::literal).toArray(Component[]::new);
        return new SignText(lines, lines, DyeColor.BLACK, false);
    }

    static boolean canWritePlaque(SignText front, SignText back, boolean waxed, SignText expected) {
        SignText blank = new SignText();
        return sameSignText(back, blank) && (sameSignText(front, expected) || !waxed && sameSignText(front, blank));
    }

    private static boolean sameSignText(SignText left, SignText right) {
        return left.getColor() == right.getColor() && left.hasGlowingText() == right.hasGlowingText()
                && Arrays.equals(left.getMessages(false), right.getMessages(false))
                && Arrays.equals(left.getMessages(true), right.getMessages(true));
    }

    record Site(BlockPos origin, int[] legs) {}

    /** Accept the historical origin-only plan, but never reinterpret corrupt versioned data as that plan. */
    static Site readSite(CompoundTag journal) {
        int[] legs = new int[4];
        boolean versioned = journal.contains("archiveSupportVersion");
        if (!versioned) for (int i = 0; i < legs.length; i++) {
            if (journal.contains("archiveLeg" + i)) throw new IllegalStateException("Archive support legs lack a version");
        }
        if (!journal.contains("archiveOrigin")) {
            if (versioned || journal.getBoolean("communal_archive")) throw new IllegalStateException("Archive journal lacks its origin");
            return null;
        }
        if (!journal.contains("archiveOrigin", Tag.TAG_LONG)) throw new IllegalStateException("Invalid archive origin tag");
        BlockPos origin = BlockPos.of(journal.getLong("archiveOrigin"));
        if (Math.abs((long) origin.getX()) > 29_999_995 || Math.abs((long) origin.getZ()) > 29_999_995) {
            throw new IllegalStateException("Invalid archive origin coordinates");
        }
        if (versioned) {
            if (!journal.contains("archiveSupportVersion", Tag.TAG_INT) || journal.getInt("archiveSupportVersion") != 1) {
                throw new IllegalStateException("Unsupported archive support version");
            }
            for (int i = 0; i < legs.length; i++) {
                String key = "archiveLeg" + i;
                if (!journal.contains(key, Tag.TAG_INT)) throw new IllegalStateException("Archive journal lacks a valid " + key);
                legs[i] = journal.getInt(key);
                if (legs[i] < 0 || legs[i] > 16) throw new IllegalStateException("Invalid archived pavilion support depth");
            }
        }
        return new Site(origin, legs);
    }

    private static Site findSite(ServerLevel level, BlockPos anchor) {
        for (int candidate = 0; candidate < 800; candidate++) {
            int[] offset = ArchiveText.candidate(candidate);
            BlockPos center = anchor.offset(offset[0], 0, offset[1]);
            int floorY = level.getMinBuildHeight() + 1;
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++)
                floorY = Math.max(floorY, level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        center.offset(x, 0, z)).getY());
            if (floorY + 4 >= level.getMaxBuildHeight()) continue;
            BlockPos origin = new BlockPos(center.getX(), floorY, center.getZ());
            boolean safe = true;
            for (int x = -4; x <= 4 && safe; x++) for (int z = -4; z <= 4 && safe; z++) {
                BlockPos base = origin.offset(x, 0, z);
                if (!level.getWorldBorder().isWithinBounds(base)) { safe = false; break; }
                for (int y = 0; y <= 4; y++) if (!level.getBlockState(base.above(y)).isAir()
                        || !level.getFluidState(base.above(y)).isEmpty()) { safe = false; break; }
            }
            if (!safe) continue;
            int[] legs = new int[4];
            int i = 0;
            for (int x : new int[]{-4, 4}) for (int z : new int[]{-4, 4}) {
                BlockPos below = origin.offset(x, -1, z);
                int depth = 0;
                while (depth <= 16 && level.getBlockState(below).isAir()
                        && level.getFluidState(below).isEmpty() && level.getBlockEntity(below) == null) {
                    depth++;
                    below = below.below();
                }
                if (depth > 16 || below.getY() <= level.getMinBuildHeight()
                        || !level.getBlockState(below).isSolidRender(level, below)
                        || !level.getFluidState(below).isEmpty() || level.getBlockEntity(below) != null) {
                    safe = false; break;
                }
                legs[i++] = depth;
            }
            if (safe) return new Site(origin, legs);
        }
        throw new IllegalStateException("No unobstructed, naturally supported 9x9 archive site in 800 bounded candidates; terrain left intact");
    }

    private static Map<BlockPos, BlockState> plan(Site site) {
        BlockPos origin = site.origin();
        Map<BlockPos, BlockState> plan = new LinkedHashMap<>();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            plan.put(origin.offset(x, 0, z), Blocks.OAK_PLANKS.defaultBlockState());
            plan.put(origin.offset(x, 4, z), Blocks.OAK_PLANKS.defaultBlockState());
        }
        for (int x : new int[]{-4, 4}) for (int z : new int[]{-4, 4}) for (int y = 1; y <= 3; y++)
            plan.put(origin.offset(x, y, z), Blocks.OAK_LOG.defaultBlockState());
        // Durable per-corner depths make a partially placed pavilion replay the same plan.
        int i = 0;
        for (int x : new int[]{-4, 4}) for (int z : new int[]{-4, 4}) {
            for (int down = 1; down <= site.legs()[i]; down++)
                plan.put(origin.offset(x, -down, z), Blocks.OAK_LOG.defaultBlockState());
            i++;
        }
        // Wall sign has a solid backing and is placed after the backing, never floating.
        plan.put(origin.offset(0, 1, -3), Blocks.OAK_PLANKS.defaultBlockState());
        plan.put(origin.offset(0, 1, -4), Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.NORTH));
        plan.put(origin.offset(0, 1, 2), Blocks.CHEST.defaultBlockState());
        return plan;
    }
}
