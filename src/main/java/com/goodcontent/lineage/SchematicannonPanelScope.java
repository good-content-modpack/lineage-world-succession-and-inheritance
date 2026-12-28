package com.goodcontent.lineage;

import net.minecraft.core.BlockPos;

/** Same bounds and menu identity for rendering, scroll, and every mouse button. */
final class SchematicannonPanelScope {
    static final int WIDTH = 196;
    static final int HEIGHT = 170;
    static final int VISIBLE_ROWS = 6;
    record Location(int x, int y, boolean overlay, boolean panelVisible, int toggleX, int toggleY, int toggleWidth) {
        boolean onToggle(double px, double py) {
            return overlay && px >= toggleX && px < toggleX + toggleWidth && py >= toggleY && py < toggleY + 16;
        }
    }

    static Location location(int width, int height, int left, int top, boolean expanded) {
        int sideX = left - WIDTH - 4;
        int y = Math.max(0, Math.min(top, height - HEIGHT));
        if (sideX >= 4) return new Location(sideX, y, false, true, 0, 0, 0);
        int x = Math.max(0, (width - WIDTH) / 2);
        int bx = expanded ? x + WIDTH - 57 : Math.max(4, Math.min(left, width - 100));
        return new Location(x, y, true, expanded, bx, expanded ? y + 4 : Math.max(2, top - 19), expanded ? 51 : 96);
    }

    static int revealRow(int current, int row, int count) {
        int max = Math.max(0, count - VISIBLE_ROWS);
        int start = Math.max(0, Math.min(current, max));
        if (row < 0) return start;
        if (row < start) return row;
        return row >= start + VISIBLE_ROWS ? Math.min(max, row - VISIBLE_ROWS + 1) : start;
    }

    static String compactCount(int value) {
        if (value < 1000) return Integer.toString(value);
        if (value < 1_000_000) return value / 1000 + "k";
        if (value < 1_000_000_000) return value / 1_000_000 + "m";
        return value / 1_000_000_000 + "b";
    }

    static boolean contains(int x, int y, double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + WIDTH && mouseY >= y && mouseY < y + HEIGHT;
    }

    static boolean matches(int currentMenu, BlockPos currentPos, int menu, BlockPos pos) {
        return currentMenu == menu && currentPos.equals(pos);
    }

    private SchematicannonPanelScope() {}
}
