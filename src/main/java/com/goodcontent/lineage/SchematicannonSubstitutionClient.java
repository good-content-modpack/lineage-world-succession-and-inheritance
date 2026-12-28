package com.goodcontent.lineage;

import com.simibubi.create.content.schematics.cannon.SchematicannonScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.List;

public final class SchematicannonSubstitutionClient {
    private static final int PANEL_WIDTH = SchematicannonPanelScope.WIDTH;
    private static final int ROW_RIGHT = 137;
    private static final int ACTION_LEFT = 140;
    private static final int ACTION_RIGHT = 191;
    private static SchematicannonSubstitutionNetwork.StatePacket state;
    private static ResourceLocation selected;
    private static int scroll;
    private static int ticks;
    private static boolean expanded;

    private SchematicannonSubstitutionClient() {}

    static void accept(Connection source, SchematicannonSubstitutionNetwork.StatePacket packet) {
        var minecraft = Minecraft.getInstance();
        if (minecraft.getConnection() == null || minecraft.getConnection().getConnection() != source
                || !(minecraft.screen instanceof SchematicannonScreen screen) || !matches(screen, packet)) return;
        state = packet;
        if (selected == null || packet.rows().stream().noneMatch(row -> row.source().equals(selected))) {
            int index = preferredRow(packet.rows());
            selected = index < 0 ? null : packet.rows().get(index).source();
            scroll = SchematicannonPanelScope.revealRow(scroll, index, packet.rows().size());
        }
        scroll = SchematicannonPanelScope.revealRow(scroll, -1, packet.rows().size());
    }

    static int preferredRow(List<SchematicannonSubstitutions.Row> rows) {
        for (int index = 0; index < rows.size(); index++) if (rows.get(index).target() != null) return index;
        return rows.isEmpty() ? -1 : 0;
    }

    @SubscribeEvent
    public static void init(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof SchematicannonScreen screen) || screen.getMenu().contentHolder == null) return;
        state = null; selected = null; scroll = ticks = 0; expanded = false;
        SchematicannonSubstitutionNetwork.request(screen.getMenu().containerId, screen.getMenu().contentHolder.getBlockPos());
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(Minecraft.getInstance().screen instanceof SchematicannonScreen screen)
                || screen.getMenu().contentHolder == null || ++ticks % 20 != 0) return;
        SchematicannonSubstitutionNetwork.request(screen.getMenu().containerId, screen.getMenu().contentHolder.getBlockPos());
    }

    @SubscribeEvent
    public static void render(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof SchematicannonScreen screen) || !matches(screen, state)) return;
        var panel = panel(screen);
        if (panel.panelVisible()) renderPanel(panel, event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
        if (panel.overlay()) {
            var g = event.getGuiGraphics(); var font = Minecraft.getInstance().font;
            g.fill(panel.toggleX(), panel.toggleY(), panel.toggleX() + panel.toggleWidth(), panel.toggleY() + 16, 0xff633946);
            String label = Component.translatable(expanded ? "screen.lineage.substitutions.hide" : "screen.lineage.substitutions").getString();
            g.drawString(font, fit(font, label, panel.toggleWidth() - 6), panel.toggleX() + 3, panel.toggleY() + 4, 0xffffffff, false);
        }
    }

    private static void renderPanel(SchematicannonPanelScope.Location panel, GuiGraphics graphics, int mouseX, int mouseY) {
        int x = panel.x(), y = panel.y();
        var font = Minecraft.getInstance().font;
        int width = PANEL_WIDTH;
        graphics.fill(x, y, x + width, y + SchematicannonPanelScope.HEIGHT, 0xf01c1822);
        graphics.fill(x + 2, y + 2, x + width - 2, y + 21, 0xff4b3658);
        var title = Component.translatable("screen.lineage.substitutions").getString();
        graphics.drawString(font, fit(font, title, panel.overlay() ? 124 : width - 14), x + 7, y + 8, 0xfff2dcff, false);
        List<SchematicannonSubstitutions.Row> rows = state.rows();
        if (rows.isEmpty()) {
            graphics.drawWordWrap(Minecraft.getInstance().font, Component.translatable("screen.lineage.substitutions.empty"), x + 8, y + 30, width - 16, 0xffbdb3c5);
        }
        int first = SchematicannonPanelScope.revealRow(scroll, -1, rows.size());
        Component rowHint = null;
        for (int visible = 0; visible < SchematicannonPanelScope.VISIBLE_ROWS && first + visible < rows.size(); visible++) {
            var row = rows.get(first + visible);
            int rowY = y + 26 + visible * 20;
            int color = row.source().equals(selected) ? 0xff5f4770 : 0xff302838;
            graphics.fill(x + 5, rowY, x + ROW_RIGHT, rowY + 18, color);
            ItemStack icon = new ItemStack(BuiltInRegistries.BLOCK.get(row.source()));
            graphics.renderItem(icon, x + 7, rowY + 1);
            String exact = row.available() + "/" + row.required();
            String counts = font.width(exact) <= 58 ? exact : fit(font, compact(row.available()) + "/" + compact(row.required()), 58);
            int countX = x + ROW_RIGHT - 4 - font.width(counts);
            String name = icon.getHoverName().getString();
            graphics.drawString(font, fit(font, name, countX - (x + 29)), x + 26, rowY + 3,
                    row.available() < row.required() ? 0xffffb0a8 : 0xffe5dde9, false);
            graphics.drawString(font, counts, countX, rowY + 3, 0xffc8bdcf, false);
            if (mouseX >= x + 5 && mouseX < x + ROW_RIGHT && mouseY >= rowY && mouseY < rowY + 18)
                rowHint = Component.translatable("screen.lineage.substitutions.row", name, row.available(), row.required());
        }
        graphics.drawString(Minecraft.getInstance().font, Component.translatable("screen.lineage.fallback"), x + ACTION_LEFT, y + 26, 0xffc8bdcf, false);
        graphics.fill(x + 155, y + 40, x + 175, y + 60, 0xff0e0c11);
        var selectedRow = selectedRow();
        if (selectedRow != null && selectedRow.target() != null) {
            graphics.renderItem(new ItemStack(BuiltInRegistries.BLOCK.get(selectedRow.target())), x + 157, y + 42);
        }
        if (selectedRow != null) {
            int summaryColor = selectedRow.fallbackNeeded() > 0 ? 0xffffd0a8 : 0xffa8e6b1;
            drawCount(graphics, x + ACTION_LEFT, y + 68, "Need ", selectedRow.fallbackNeeded(), summaryColor);
            drawCount(graphics, x + ACTION_LEFT, y + 80, "Pool ", selectedRow.fallbackAvailable(), summaryColor);
            drawCount(graphics, x + ACTION_LEFT, y + 92, "Est ≤ ", selectedRow.covered(), summaryColor);
            if (mouseX >= x + ACTION_LEFT && mouseX < x + ACTION_RIGHT && mouseY >= y + 66 && mouseY < y + 103)
                rowHint = Component.translatable("screen.lineage.substitutions.estimate", selectedRow.fallbackNeeded(),
                        selectedRow.fallbackAvailable(), selectedRow.covered());
        }
        graphics.fill(x + ACTION_LEFT, y + 126, x + ACTION_RIGHT, y + 143, 0xff493b50);
        graphics.drawString(Minecraft.getInstance().font, Component.translatable("screen.lineage.clear"), x + 151, y + 131, 0xffffffff, false);
        graphics.fill(x + ACTION_LEFT, y + 147, x + ACTION_RIGHT, y + 164, 0xff633946);
        graphics.drawString(Minecraft.getInstance().font, Component.translatable("screen.lineage.clear_all"), x + 143, y + 152, 0xffffffff, false);
        if (mouseX >= x + 155 && mouseX < x + 175 && mouseY >= y + 40 && mouseY < y + 60) {
            rowHint = Component.translatable("screen.lineage.ghost_hint");
        }
        if (rowHint != null) graphics.renderTooltip(font, rowHint, mouseX, mouseY);
    }

    @SubscribeEvent
    public static void mouse(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!(event.getScreen() instanceof SchematicannonScreen screen) || !matches(screen, state)) return;
        var panel = panel(screen);
        int x = panel.x(), y = panel.y();
        double mouseX = event.getMouseX(), mouseY = event.getMouseY();
        if (panel.onToggle(mouseX, mouseY)) {
            event.setCanceled(true);
            if (event.getButton() == 0) {
                expanded = !expanded;
                for (int i = 0; i < state.rows().size(); i++) if (state.rows().get(i).source().equals(selected)) {
                    scroll = SchematicannonPanelScope.revealRow(scroll, i, state.rows().size());
                    break;
                }
            }
            return;
        }
        if (!panel.panelVisible() || !SchematicannonPanelScope.contains(x, y, mouseX, mouseY)) return;
        event.setCanceled(true);
        if (event.getButton() != 0) return;
        int first = SchematicannonPanelScope.revealRow(scroll, -1, state.rows().size());
        if (mouseX >= x + 5 && mouseX < x + ROW_RIGHT && mouseY >= y + 26 && mouseY < y + 146) {
            int index = first + ((int) mouseY - y - 26) / 20;
            if (index >= 0 && index < state.rows().size()) selected = state.rows().get(index).source();
            return;
        }
        int menu = screen.getMenu().containerId;
        BlockPos pos = screen.getMenu().contentHolder.getBlockPos();
        if (selected != null && mouseX >= x + 155 && mouseX < x + 175 && mouseY >= y + 40 && mouseY < y + 60) {
            ItemStack carried = screen.getMenu().getCarried();
            if (carried.getItem() instanceof BlockItem item) {
                SchematicannonSubstitutionNetwork.edit(SchematicannonSubstitutionNetwork.EditKind.SET, menu, pos, selected,
                        BuiltInRegistries.BLOCK.getKey(item.getBlock()));
            } else if (carried.isEmpty()) {
                SchematicannonSubstitutionNetwork.edit(SchematicannonSubstitutionNetwork.EditKind.CLEAR, menu, pos, selected, null);
            }
            return;
        }
        if (selected != null && mouseX >= x + ACTION_LEFT && mouseX < x + ACTION_RIGHT && mouseY >= y + 126 && mouseY < y + 143) {
            SchematicannonSubstitutionNetwork.edit(SchematicannonSubstitutionNetwork.EditKind.CLEAR, menu, pos, selected, null);
            return;
        }
        if (mouseX >= x + ACTION_LEFT && mouseX < x + ACTION_RIGHT && mouseY >= y + 147 && mouseY < y + 164) {
            SchematicannonSubstitutionNetwork.edit(SchematicannonSubstitutionNetwork.EditKind.CLEAR_ALL, menu, pos, null, null);
        }
    }

    @SubscribeEvent
    public static void scroll(ScreenEvent.MouseScrolled.Pre event) {
        if (!(event.getScreen() instanceof SchematicannonScreen screen) || !matches(screen, state)) return;
        var panel = panel(screen);
        if (!panel.panelVisible() || !SchematicannonPanelScope.contains(panel.x(), panel.y(), event.getMouseX(), event.getMouseY())) return;
        scroll = SchematicannonPanelScope.revealRow(scroll + (event.getScrollDelta() < 0 ? 1 : -1), -1, state.rows().size());
        event.setCanceled(true);
    }

    private static boolean matches(SchematicannonScreen screen, SchematicannonSubstitutionNetwork.StatePacket packet) {
        var menu = screen.getMenu();
        return packet != null && menu.contentHolder != null && SchematicannonPanelScope.matches(menu.containerId,
                menu.contentHolder.getBlockPos(), packet.menu(), packet.pos());
    }

    private static SchematicannonSubstitutions.Row selectedRow() {
        if (state == null || selected == null) return null;
        return state.rows().stream().filter(row -> row.source().equals(selected)).findFirst().orElse(null);
    }

    private static SchematicannonPanelScope.Location panel(SchematicannonScreen screen) {
        return SchematicannonPanelScope.location(screen.width, screen.height, screen.getGuiLeft(), screen.getGuiTop(), expanded);
    }

    private static String compact(int value) { return SchematicannonPanelScope.compactCount(value); }

    private static void drawCount(GuiGraphics graphics, int x, int y, String label, int value, int color) {
        var font = Minecraft.getInstance().font;
        String exact = label + value;
        graphics.drawString(font, font.width(exact) <= ACTION_RIGHT - ACTION_LEFT ? exact
                : fit(font, label + compact(value), ACTION_RIGHT - ACTION_LEFT), x, y, color, false);
    }

    private static String fit(net.minecraft.client.gui.Font font, String value, int width) {
        if (font.width(value) <= width) return value;
        return width < font.width("…") ? "" : font.plainSubstrByWidth(value, width - font.width("…")) + "…";
    }
}
