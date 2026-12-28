package com.goodcontent.lineage;

final class WorldCondenserLayout {
    static final int MAX_WIDTH = 420;
    static final int MAX_HEIGHT = 226;
    static final int VIEWPORT_MARGIN = 8;
    static final int GRAPH_ARROW_WIDTH = 30;
    static final int GRAPH_ARROW_GAP = 6;
    static final int GRAPH_CARD_HEIGHT = 30;

    static int panelWidth(int viewportWidth) {
        return Math.max(1, Math.min(MAX_WIDTH, viewportWidth - VIEWPORT_MARGIN));
    }

    static int panelHeight(int viewportHeight) {
        return Math.max(1, Math.min(MAX_HEIGHT, viewportHeight - VIEWPORT_MARGIN));
    }

    static int contentWidth(int panelWidth) {
        return Math.max(1, panelWidth - 20);
    }

    static boolean compact(int panelWidth, int panelHeight) {
        return panelWidth < MAX_WIDTH || panelHeight < MAX_HEIGHT;
    }

    static int tabTop(int panelWidth, int panelHeight) {
        return compact(panelWidth, panelHeight) ? 32 : 42;
    }

    static int contentTop(int panelWidth, int panelHeight) {
        return compact(panelWidth, panelHeight) ? 58 : 72;
    }

    static int graphTop(int panelWidth, int panelHeight) {
        return compact(panelWidth, panelHeight) ? 70 : 84;
    }

    static int tabWidth(int contentWidth) {
        return Math.max(1, (contentWidth - 10) / 3);
    }

    static int graphWidth(int contentWidth) { return Math.max(1, contentWidth - GRAPH_ARROW_WIDTH - GRAPH_ARROW_GAP); }

    static int graphViewport(int panelWidth, int panelHeight) {
        return Math.max(0, panelHeight - 12 - graphTop(panelWidth, panelHeight));
    }

    static int maxGraphScroll(int lastCardTop, int viewport) { return Math.max(0, lastCardTop + GRAPH_CARD_HEIGHT - viewport); }

    static int graphStep(int viewport) { return Math.max(1, Math.min(78, viewport - GRAPH_CARD_HEIGHT)); }

    static boolean graphVisible(int cardTop, int scroll, int viewport) {
        return cardTop >= scroll && cardTop + GRAPH_CARD_HEIGHT <= scroll + viewport;
    }

    static int graphNodeWidth(int contentWidth, int column, int preferredWidth) {
        if (preferredWidth <= 120) return Math.min(preferredWidth, Math.max(1, (contentWidth - 16) / 3));
        return Math.min(preferredWidth, Math.max(1, contentWidth - 40));
    }

    static int graphNodeX(int contentWidth, int column, int nodeWidth) {
        if (column == 0) return 0;
        if (column == 2) return contentWidth - nodeWidth;
        return (contentWidth - nodeWidth) / 2;
    }

    static java.util.Optional<String> nextUnusedBiome(java.util.List<String> allowed, java.util.List<String> selected, int slot) {
        String current = slot < selected.size() ? selected.get(slot) : null;
        int currentIndex = current == null ? -1 : allowed.indexOf(current);
        for (int offset = 1; offset <= allowed.size(); offset++) {
            String candidate = allowed.get(Math.floorMod(currentIndex + offset, allowed.size()));
            if (!candidate.equals(current) && !selected.contains(candidate)) return java.util.Optional.of(candidate);
        }
        return java.util.Optional.empty();
    }

    private WorldCondenserLayout() {}
}
