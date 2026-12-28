package com.goodcontent.lineage;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.fml.loading.FMLPaths;

import java.util.List;

public final class WorldCondenserScreen extends AbstractContainerScreen<WorldCondenserMenu> {
    private record GraphNode(String id, String label, int column, int virtualY, int width, boolean free) {}
    private static final GraphNode[] GRAPH = {
            new GraphNode("schematicannon_start", "Schematicannon Start", 1, 24, 200, false),
            new GraphNode("embark_budget_iv", "Embark Budget IV · 18", 1, 82, 170, false),
            new GraphNode("embark_budget_iii", "Embark Budget III · 15", 1, 126, 170, false),
            new GraphNode("embark_budget_ii", "Embark Budget II · 12", 1, 170, 170, false),
            new GraphNode("embark_budget_i", "Embark Budget I · 9", 1, 214, 170, false),
            new GraphNode("free_embark", "Embark Mode · 6", 1, 266, 180, true),
            new GraphNode("class_wayfinder", "Wayfinder", 0, 322, 120, false),
            new GraphNode("class_field_cook", "Field Cook", 1, 322, 120, false),
            new GraphNode("class_rail_scout", "Rail Scout", 2, 322, 120, false),
            new GraphNode("class_flood_runner", "Flood Runner", 0, 364, 120, false),
            new GraphNode("class_market_runner", "Market Runner", 1, 364, 120, false),
            new GraphNode("class_trail_wrangler", "Trail Wrangler", 2, 364, 120, false),
            new GraphNode("biome_selection", "Biome Selection", 1, 424, 180, false)
    };
    private static final int GRAPH_LAST_TOP = java.util.Arrays.stream(GRAPH).mapToInt(GraphNode::virtualY).max().orElse(0);
    private int seenRevision = -1;
    private int tab;
    private int localIndex;
    private final SchematicSelector.Published published = new SchematicSelector.Published();
    private int perkScroll = Integer.MAX_VALUE;
    private List<SchematicLocalStore.Entry> localSchematics = List.of();
    private String localSchematicError = "";
    private boolean recoveryArmed;

    public WorldCondenserScreen(WorldCondenserMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 420;
        imageHeight = 226;
        tab = menu.initialTab();
    }

    @Override protected void init() {
        imageWidth = WorldCondenserLayout.panelWidth(width);
        imageHeight = WorldCondenserLayout.panelHeight(height);
        super.init();
        PrestigeClientState.clear();
        if (tab == 1) refreshLocalSchematics(false);
        rebuild();
        requestCurrentTab();
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (seenRevision != PrestigeClientState.revision()) {
            recoveryArmed = false;
            rebuild();
        }
    }

    private void rebuild() {
        clearWidgets();
        seenRevision = PrestigeClientState.revision();
        var state = currentState();
        if (state == null) return;
        if (!state.error().isEmpty()) {
            int width = WorldCondenserLayout.contentWidth(imageWidth);
            int x = leftPos + 10;
            boolean recoverable = WorldCondenserAccess.canRecover(state.operator(), menu.remote(), state.recovery())
                    && SchematicLibrary.validDigest(state.recoveryToken());
            Button retry = Button.builder(Component.literal("Retry"), button -> {
                recoveryArmed = false;
                PrestigeClientState.clear();
                rebuild();
                requestCurrentTab();
            })
                    .bounds(x, topPos + imageHeight - 28, recoverable ? Math.max(64, width / 3) : width, 20).build();
            addRenderableWidget(retry);
            if (recoverable) {
                String subject = state.recovery() == PrestigeService.Recovery.DISCARD_STAGED ? "staged state" : "draft state";
                Button recover = Button.builder(Component.literal(recoveryArmed
                                ? "CONFIRM DISCARD " + subject.toUpperCase(java.util.Locale.ROOT)
                                : "Discard invalid " + subject), button -> {
                            if (state != currentState() || seenRevision != PrestigeClientState.revision()) {
                                recoveryArmed = false;
                                rebuild();
                            } else if (!recoveryArmed) {
                                recoveryArmed = true;
                                rebuild();
                            } else {
                                recoveryArmed = false;
                                PrestigeNetwork.sendAction(PrestigeNetwork.Action.RECOVER_INVALID, actionPos(), state.recoveryToken());
                                PrestigeClientState.clear();
                                rebuild();
                                requestCurrentTab(); // Ordered after recovery, and never adopts another tab's reply.
                            }
                        }).bounds(x + retry.getWidth() + 6, topPos + imageHeight - 28,
                                Math.max(1, width - retry.getWidth() - 6), 20).build();
                recover.setTooltip(Tooltip.create(Component.literal(
                        "Deletes only invalid uncommitted Prestige draft/stage files after the server revalidates them.")));
                addRenderableWidget(recover);
            }
            return;
        }
        int x = leftPos + 10;
        int contentWidth = WorldCondenserLayout.contentWidth(imageWidth);
        int tabWidth = Math.max(1, (contentWidth - 15) / 4);
        int tabY = WorldCondenserLayout.tabTop(imageWidth, imageHeight);
        addRenderableWidget(tabButton("Reset", x, tabY, tabWidth, 0));
        addRenderableWidget(tabButton("Library", x + tabWidth + 5, tabY, tabWidth, 1));
        addRenderableWidget(tabButton("Class", x + (tabWidth + 5) * 2, tabY, tabWidth, 2));
        Button axioms = Button.builder(Component.literal("Axioms"), button ->
                com.goodcontent.lineage.worldshaping.WorldAxiomNetwork.requestOpen())
                .bounds(x + (tabWidth + 5) * 3, topPos + tabY, tabWidth, 20).build();
        axioms.setTooltip(Tooltip.create(Component.literal("World Axioms — " + com.goodcontent.lineage.worldshaping.AxiomCatalog.nodes().size()
                + " independent successor laws; separate from Class and Embark")));
        addRenderableWidget(axioms);
        if (tab == 0) rebuildReset(state, x);
        else if (tab == 1) rebuildSchematics(state, x);
        else rebuildPerks(state, x);
    }

    private Button tabButton(String label, int x, int y, int width, int value) {
        return Button.builder(Component.literal((tab == value ? "> " : "") + label), button -> {
            switchTab(value);
        }).bounds(x, topPos + y, width, 20).build();
    }

    private void rebuildReset(PrestigeNetwork.StatePacket state, int x) {
        int width = WorldCondenserLayout.contentWidth(imageWidth);
        int y = topPos + WorldCondenserLayout.contentTop(imageWidth, imageHeight);
        boolean compact = WorldCondenserLayout.compact(imageWidth, imageHeight);
        int rowGap = compact ? 22 : 24;
        for (int slot = 0; slot < 3; slot++) {
            String label = switch (slot) { case 0 -> "Primary"; case 1 -> "Secondary"; default -> "Tertiary"; };
            String selected = slot < state.selectedBiomes().size() ? state.selectedBiomes().get(slot) : "";
            boolean enabled = WorldCondenserAccess.canEditDraft(state.operator(), menu.remote(), state.status())
                    && (slot == 0 || state.selectedBiomes().size() >= slot);
            int buttonWidth = slot == 0 ? width : Math.max(1, width - 70);
            int selectedSlot = slot;
            var next = WorldCondenserLayout.nextUnusedBiome(state.biomes(), state.selectedBiomes(), slot);
            Button biome = Button.builder(Component.literal(label + ": " + (selected.isEmpty() ? "none" : shortText(selected, 34))), button ->
                    next.ifPresent(choice -> PrestigeNetwork.sendAction(biomeAction(selectedSlot), actionPos(), choice)))
                    .bounds(x, y, buttonWidth, 20).build();
            biome.active = enabled && next.isPresent();
            addRenderableWidget(biome);
            if (slot > 0) {
                Button clear = Button.builder(Component.literal("Clear"), button ->
                        PrestigeNetwork.sendAction(biomeAction(selectedSlot), actionPos(), "clear"))
                        .bounds(x + width - 64, y, 64, 20).build();
                clear.active = enabled && !selected.isEmpty();
                addRenderableWidget(clear);
            }
            y += rowGap;
        }
        {
            int actionWidth = Math.max(52, Math.min(88, (width - 12) / 4));
            Button stage = Button.builder(Component.literal("Stage reset"), button ->
                    PrestigeNetwork.sendAction(PrestigeNetwork.Action.STAGE, actionPos(), ""))
                    .bounds(x, y, actionWidth, 20).build();
            stage.active = WorldCondenserAccess.canEditDraft(state.operator(), menu.remote(), state.status())
                    && !state.selectedBiomes().isEmpty();
            addRenderableWidget(stage);
            Button cancel = Button.builder(Component.literal("Cancel stage"), button ->
                    PrestigeNetwork.sendAction(PrestigeNetwork.Action.CANCEL, actionPos(), ""))
                    .bounds(x + actionWidth + 6, y, actionWidth, 20).build();
            cancel.active = WorldCondenserAccess.canCommit(state.operator(), menu.remote(), state.status());
            addRenderableWidget(cancel);
            y += rowGap;
            Button commit = Button.builder(Component.literal("COMMIT PERMANENT RESET"), button ->
                    PrestigeNetwork.sendAction(PrestigeNetwork.Action.COMMIT, actionPos(), ""))
                .bounds(x, y, width, 20).build();
            commit.active = WorldCondenserAccess.canCommit(state.operator(), menu.remote(), state.status());
            addRenderableWidget(commit);
        }
    }

    private static PrestigeNetwork.Action biomeAction(int slot) {
        return switch (slot) {
            case 0 -> PrestigeNetwork.Action.SET_BIOME_1;
            case 1 -> PrestigeNetwork.Action.SET_BIOME_2;
            case 2 -> PrestigeNetwork.Action.SET_BIOME_3;
            default -> throw new IllegalArgumentException("invalid biome slot");
        };
    }

    private void rebuildPerks(PrestigeNetwork.StatePacket state, int x) {
        int contentWidth = WorldCondenserLayout.contentWidth(imageWidth);
        int graphTop = WorldCondenserLayout.graphTop(imageWidth, imageHeight);
        int viewport = WorldCondenserLayout.graphViewport(imageWidth, imageHeight);
        int maximum = WorldCondenserLayout.maxGraphScroll(GRAPH_LAST_TOP, viewport);
        int step = WorldCondenserLayout.graphStep(viewport);
        perkScroll = Math.min(maximum, perkScroll);
        int arrowWidth = WorldCondenserLayout.GRAPH_ARROW_WIDTH;
        addRenderableWidget(Button.builder(Component.literal("↑"), button -> scrollPerks(-step))
                .bounds(x + contentWidth - arrowWidth, topPos + graphTop, arrowWidth, 20).build()).active = perkScroll > 0;
        addRenderableWidget(Button.builder(Component.literal("↓"), button -> scrollPerks(step))
                .bounds(x + contentWidth - arrowWidth, topPos + graphTop + 24, arrowWidth, 20).build()).active = perkScroll < maximum;
        for (GraphNode node : GRAPH) {
            int y = topPos + graphTop + node.virtualY() - perkScroll;
            if (!WorldCondenserLayout.graphVisible(node.virtualY(), perkScroll, viewport)) continue;
            int bx = graphX(x, node);
            if (node.free()) addFreeNode(state, node, bx, y);
            else addPerkButton(state, node.id(), node.label(), bx, y, graphNodeWidth(node));
        }
    }

    private int graphX(int x, GraphNode node) {
        int graphWidth = WorldCondenserLayout.graphWidth(WorldCondenserLayout.contentWidth(imageWidth));
        int nodeWidth = graphNodeWidth(node);
        return x + WorldCondenserLayout.graphNodeX(graphWidth, node.column(), nodeWidth);
    }

    private int graphNodeWidth(GraphNode node) {
        int graphWidth = WorldCondenserLayout.graphWidth(WorldCondenserLayout.contentWidth(imageWidth));
        return WorldCondenserLayout.graphNodeWidth(graphWidth, node.column(), node.width());
    }

    private void addFreeNode(PrestigeNetwork.StatePacket state, GraphNode node, int x, int y) {
        boolean unlocked = hasAllClasses(state);
        Button button = Button.builder(Component.literal((unlocked ? "◆ " : "◇ ") + node.label() + " · FREE"), ignored -> {})
                .bounds(x, y, graphNodeWidth(node), 30).build();
        button.active = false;
        button.setTooltip(Tooltip.create(Component.literal(
                "Replaces class selection with a 6-point Embark screen when all six classes are selected.")));
        addRenderableWidget(button);
    }

    private void addPerkButton(PrestigeNetwork.StatePacket state, String id, String label, int x, int y, int width) {
        boolean selected = state.perks().contains(id);
        Button button = Button.builder(Component.literal((selected ? "✓ " : "") + label), ignored ->
                PrestigeNetwork.sendAction(PrestigeNetwork.Action.TOGGLE_PERK, actionPos(), id))
                .bounds(x, y, width, 30).build();
        button.setTooltip(Tooltip.create(Component.literal(perkDescription(id))));
        button.active = !menu.remote() && state.status().equals("draft");
        addRenderableWidget(button);
    }

    private static String perkDescription(String id) {
        return switch (id) {
            case "biome_selection" -> "Choose up to three ordered spawn-biome preferences for each successor.";
            case "class_wayfinder" -> "Unlock the Wayfinder starting class after Biome Selection.";
            case "class_field_cook" -> "Unlock the Field Cook starting class after Biome Selection.";
            case "class_rail_scout" -> "Unlock the Rail Scout starting class after Biome Selection.";
            case "class_flood_runner" -> "Unlock the Flood Runner starting class after Biome Selection.";
            case "class_market_runner" -> "Unlock the Market Runner starting class after Biome Selection.";
            case "class_trail_wrangler" -> "Unlock the Trail Wrangler starting class after Biome Selection.";
            case "embark_budget_i" -> "Increase the Embark budget from 6 to 9 points.";
            case "embark_budget_ii" -> "Increase the Embark budget from 9 to 12 points.";
            case "embark_budget_iii" -> "Increase the Embark budget from 12 to 15 points.";
            case "embark_budget_iv" -> "Increase the Embark budget from 15 to 18 points.";
            case "schematicannon_start" -> "After every other paid perk, give each player one Schematicannon when onboarding completes.";
            default -> id;
        };
    }

    private static boolean hasAllClasses(PrestigeNetwork.StatePacket state) {
        return state.perks().contains("biome_selection") && state.perks().containsAll(java.util.List.of("class_wayfinder", "class_field_cook",
                "class_rail_scout", "class_flood_runner", "class_market_runner", "class_trail_wrangler"));
    }

    private void scrollPerks(int amount) {
        int maximum = WorldCondenserLayout.maxGraphScroll(GRAPH_LAST_TOP, WorldCondenserLayout.graphViewport(imageWidth, imageHeight));
        perkScroll = Math.max(0, Math.min(maximum, perkScroll + amount));
        rebuild();
    }

    private void rebuildSchematics(PrestigeNetwork.StatePacket state, int x) {
        int contentWidth = WorldCondenserLayout.contentWidth(imageWidth);
        int y = topPos + WorldCondenserLayout.contentTop(imageWidth, imageHeight);
        int actionWidth = Math.min(76, Math.max(58, contentWidth / 5));
        int arrowWidth = 24;
        int gap = 4;
        int selectWidth = Math.max(1, contentWidth - actionWidth - arrowWidth * 2 - gap * 3);
        localIndex = SchematicSelector.clamp(localIndex, localSchematics.size());
        String localLabel;
        if (!localSchematicError.isEmpty()) localLabel = "Local scan failed";
        else if (localSchematics.isEmpty()) localLabel = "No local .nbt schematics";
        else localLabel = (localIndex + 1) + "/" + localSchematics.size() + "  " + localSchematics.get(localIndex).name();
        Button local = Button.builder(Component.literal(shortText(localLabel, 34)), button -> {})
                .bounds(x, y, selectWidth, 20).build();
        local.active = false;
        local.setTooltip(Tooltip.create(Component.literal(localSchematicError.isEmpty()
                ? localSchematics.isEmpty()
                    ? "Save a structure with Create's Schematic and Quill into .minecraft/schematics, then click Refresh local."
                    : localSchematics.get(localIndex).name() + " · " + localSchematics.get(localIndex).size() + " bytes"
                : localSchematicError)));
        addRenderableWidget(local);
        Button localPrevious = Button.builder(Component.literal("<"), button -> {
            localIndex = SchematicSelector.previous(localIndex, localSchematics.size()); rebuild();
        }).bounds(x + selectWidth + gap, y, arrowWidth, 20).build();
        localPrevious.active = SchematicSelector.canCycle(localSchematics.size());
        addRenderableWidget(localPrevious);
        Button localNext = Button.builder(Component.literal(">"), button -> {
            localIndex = SchematicSelector.next(localIndex, localSchematics.size()); rebuild();
        }).bounds(x + selectWidth + gap * 2 + arrowWidth, y, arrowWidth, 20).build();
        localNext.active = SchematicSelector.canCycle(localSchematics.size());
        addRenderableWidget(localNext);
        Button publish = Button.builder(Component.literal("Publish"), button -> publishSelectedLocal())
                .bounds(x + contentWidth - actionWidth, y, actionWidth, 20).build();
        publish.active = state.operator() && !localSchematics.isEmpty();
        publish.setTooltip(Tooltip.create(Component.literal(state.operator()
                ? "Publish the selected local schematic under your player name."
                : "Permission level 4 required.")));
        addRenderableWidget(publish);
        y += 30;
        List<String> publishedIds = state.published().stream().map(PrestigeNetwork.ClientEntry::id).toList();
        int publishedIndex = published.resolve(publishedIds);
        var selectedEntry = publishedIndex < 0 ? null : state.published().get(publishedIndex);
        String label = state.published().isEmpty() ? "Library empty" : selectedEntry == null ? "Choose a published schematic"
                : (publishedIndex + 1) + "/" + state.published().size() + "  " + selectedEntry.author() + "/" + selectedEntry.name();
        Button library = Button.builder(Component.literal(shortText(label, 34)), button -> {})
                .bounds(x, y, selectWidth, 20).build();
        library.active = false;
        if (selectedEntry != null) library.setTooltip(Tooltip.create(Component.literal(label)));
        else if (state.published().isEmpty()) library.setTooltip(Tooltip.create(Component.literal(
                "No lineage schematics have been published yet.")));
        addRenderableWidget(library);
        Button libraryPrevious = Button.builder(Component.literal("<"), button -> {
            published.move(publishedIds, -1); rebuild();
        }).bounds(x + selectWidth + gap, y, arrowWidth, 20).build();
        libraryPrevious.active = !publishedIds.isEmpty() && (selectedEntry == null || SchematicSelector.canCycle(publishedIds.size()));
        addRenderableWidget(libraryPrevious);
        Button libraryNext = Button.builder(Component.literal(">"), button -> {
            published.move(publishedIds, 1); rebuild();
        }).bounds(x + selectWidth + gap * 2 + arrowWidth, y, arrowWidth, 20).build();
        libraryNext.active = libraryPrevious.active;
        addRenderableWidget(libraryNext);
        Button download = Button.builder(Component.literal("Download"), button -> {
            if (currentPublished(selectedEntry, false)) PrestigeClientState.requestDownload(actionPos(), selectedEntry);
        }).bounds(x + contentWidth - actionWidth, y, actionWidth, 20).build();
        download.active = selectedEntry != null;
        addRenderableWidget(download);
        y += 30;
        addRenderableWidget(Button.builder(Component.literal("Refresh local"), button -> refreshLocalSchematics(true))
                .bounds(x, y, Math.min(110, contentWidth), 20).build());
        if (state.operator() && selectedEntry != null) {
            addRenderableWidget(Button.builder(Component.literal("Remove selected entry"), button -> {
                if (currentPublished(selectedEntry, true)) {
                    PrestigeNetwork.sendAction(PrestigeNetwork.Action.REMOVE, actionPos(), selectedEntry.id());
                }
            }).bounds(x + 120, y, Math.min(180, Math.max(1, contentWidth - 120)), 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Back to configure"), button -> switchTab(0))
                .bounds(x, topPos + imageHeight - 28, Math.min(170, contentWidth), 20).build());
    }

    private PrestigeNetwork.StatePacket currentState() {
        var state = PrestigeClientState.state();
        return state != null && acceptsState(state) ? state : null;
    }

    boolean acceptsState(PrestigeNetwork.StatePacket state) {
        var view = tab == 0 ? PrestigeNetwork.ViewKind.RESET : tab == 1 ? PrestigeNetwork.ViewKind.SCHEMATICS : PrestigeNetwork.ViewKind.PERKS;
        return state.matches(menu.containerId, menu.pos(), view);
    }

    private boolean currentPublished(PrestigeNetwork.ClientEntry entry, boolean operatorRequired) {
        var current = currentState();
        return entry != null && current != null && (!operatorRequired || current.operator()) && current.published().contains(entry);
    }

    private static String shortText(String value, int max) {
        return value.length() <= max ? value : value.substring(0, Math.max(1, max - 1)) + "…";
    }

    private BlockPos actionPos() {
        return menu.pos();
    }

    private void refreshLocalSchematics(boolean redraw) {
        try {
            localSchematics = SchematicLocalStore.list(FMLPaths.GAMEDIR.get());
            localSchematicError = "";
            localIndex = SchematicSelector.clamp(localIndex, localSchematics.size());
        } catch (Exception error) {
            localSchematics = List.of();
            localIndex = 0;
            localSchematicError = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        }
        if (redraw) rebuild();
    }

    private void publishSelectedLocal() {
        if (localSchematics.isEmpty()) return;
        SchematicLocalStore.Entry selected = localSchematics.get(localIndex);
        try {
            byte[] data = SchematicLocalStore.read(FMLPaths.GAMEDIR.get(), selected.name());
            PrestigeNetwork.sendPublish(actionPos(), selected.name(), data);
            if (Minecraft.getInstance().player != null) Minecraft.getInstance().player.displayClientMessage(
                    Component.literal("Publishing lineage schematic " + selected.name() + "…"), false);
        } catch (Exception error) {
            if (Minecraft.getInstance().player != null) Minecraft.getInstance().player.displayClientMessage(
                    Component.literal("Schematic publication failed: " + error.getMessage()), false);
            refreshLocalSchematics(true);
        }
    }

    private void requestCurrentTab() {
        PrestigeNetwork.sendAction(tab == 0 ? PrestigeNetwork.Action.REFRESH_RESET
                : tab == 1 ? PrestigeNetwork.Action.REFRESH_SCHEMATICS : PrestigeNetwork.Action.REFRESH_PERKS, actionPos(), "");
    }

    private void switchTab(int next) {
        if (tab == next) return;
        tab = next;
        if (tab == 1) refreshLocalSchematics(false);
        PrestigeClientState.clear();
        rebuild();
        requestCurrentTab();
    }

    @Override protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xff17131f);
        graphics.fill(leftPos + 4, topPos + 4, leftPos + imageWidth - 4, topPos + 26, 0xff3a2345);
        graphics.fill(leftPos + 4, topPos + 54, leftPos + imageWidth - 4, topPos + imageHeight - 4, 0xff211a2a);
        if (tab == 2) drawGraphEdges(graphics);
    }

    private void drawGraphEdges(GuiGraphics graphics) {
        for (String id : java.util.List.of("class_wayfinder", "class_field_cook", "class_rail_scout",
                "class_flood_runner", "class_market_runner", "class_trail_wrangler")) {
            edge(graphics, "biome_selection", id);
            edge(graphics, id, "free_embark");
        }
        edge(graphics, "free_embark", "embark_budget_i");
        edge(graphics, "embark_budget_i", "embark_budget_ii");
        edge(graphics, "embark_budget_ii", "embark_budget_iii");
        edge(graphics, "embark_budget_iii", "embark_budget_iv");
        edge(graphics, "embark_budget_iv", "schematicannon_start");
    }

    private void edge(GuiGraphics graphics, String lowerId, String upperId) {
        GraphNode lower = node(lowerId), upper = node(upperId);
        if (lower == null || upper == null) return;
        int base = leftPos + 10;
        int graphTop = WorldCondenserLayout.graphTop(imageWidth, imageHeight);
        int x1 = graphX(base, lower) + graphNodeWidth(lower) / 2;
        int x2 = graphX(base, upper) + graphNodeWidth(upper) / 2;
        int y1 = topPos + graphTop + lower.virtualY() - perkScroll;
        int y2 = topPos + graphTop + upper.virtualY() - perkScroll + 30;
        if ((y1 < topPos + graphTop - 8 && y2 < topPos + graphTop - 8)
                || (y1 > graphBottom() && y2 > graphBottom())) return;
        int mid = (y1 + y2) / 2;
        int color = 0xff725f82;
        graphics.fill(x1 - 1, Math.min(y1, mid), x1 + 1, Math.max(y1, mid), color);
        graphics.fill(Math.min(x1, x2), mid - 1, Math.max(x1, x2), mid + 1, color);
        graphics.fill(x2 - 1, Math.min(mid, y2), x2 + 1, Math.max(mid, y2), color);
    }

    private static GraphNode node(String id) {
        for (GraphNode node : GRAPH) if (node.id().equals(id)) return node;
        return null;
    }

    private int graphBottom() {
        return topPos + imageHeight - 12;
    }

    @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 10, 10, 0xffe6c6ff, false);
        var state = currentState();
        if (state == null) {
            graphics.drawString(font, "Loading lineage state…", 10, 25, 0xffaaaaaa, false);
            return;
        }
        if (!state.error().isEmpty()) {
            graphics.drawString(font, "State unavailable", 10, 25, 0xffff7777, false);
            graphics.drawWordWrap(font, Component.literal(state.error()), 10, 62, imageWidth - 20, 0xffffaaaa);
            return;
        }
        graphics.drawString(font, "Generation " + state.generation() + " · Total " + state.total()
                + " · Status " + state.status(), 10, 25, 0xffdddddd, false);
        if (tab == 2) {
            boolean compact = WorldCondenserLayout.compact(imageWidth, imageHeight);
            String summary = compact ? "Build: " + state.perks().size() + "/" + state.perkBudget() + " points · bottom → top"
                    : "Upcoming build: " + state.perks().size() + "/" + state.perkBudget() + " points · progression runs bottom to top";
            graphics.drawString(font, summary, 10, compact ? 56 : 66, 0xffdddddd, false);
        }
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}
