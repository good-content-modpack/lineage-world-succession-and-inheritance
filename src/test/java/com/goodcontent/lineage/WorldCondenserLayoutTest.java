package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WorldCondenserLayoutTest {
    @Test void everyGraphCardFitsOnSomeArrowStepWithoutTouchingTheArrowGutter() {
        int[] tops = {24, 82, 126, 170, 214, 266, 322, 364, 424};
        for (int[] screen : new int[][]{{320, 180}, {455, 220}, {640, 360}}) {
            int width = WorldCondenserLayout.panelWidth(screen[0]);
            int height = WorldCondenserLayout.panelHeight(screen[1]);
            int viewport = WorldCondenserLayout.graphViewport(width, height);
            int maximum = WorldCondenserLayout.maxGraphScroll(424, viewport);
            int step = WorldCondenserLayout.graphStep(viewport);
            int content = WorldCondenserLayout.contentWidth(width);
            int board = WorldCondenserLayout.graphWidth(content);
            for (int top : tops) {
                assertTrue(java.util.stream.IntStream.iterate(maximum, offset -> offset - step)
                        .limit((maximum / step) + 2L).map(offset -> Math.max(offset, 0))
                        .anyMatch(offset -> WorldCondenserLayout.graphVisible(top, offset, viewport)), "reachable card: " + top);
            }
            for (int column = 0; column < 3; column++) {
                int card = WorldCondenserLayout.graphNodeWidth(board, column, 120);
                assertTrue(WorldCondenserLayout.graphNodeX(board, column, card) + card
                        < content - WorldCondenserLayout.GRAPH_ARROW_WIDTH);
            }
        }
    }

    @Test void exhaustedBiomePreferencesHaveNoNextCandidateRatherThanAThrow() {
        var only = java.util.List.of("plains");
        assertEquals(java.util.Optional.of("plains"), WorldCondenserLayout.nextUnusedBiome(only, java.util.List.of(), 0));
        assertTrue(WorldCondenserLayout.nextUnusedBiome(only, only, 0).isEmpty());
        assertTrue(WorldCondenserLayout.nextUnusedBiome(only, only, 1).isEmpty());
        var two = java.util.List.of("plains", "forest");
        assertEquals(java.util.Optional.of("forest"), WorldCondenserLayout.nextUnusedBiome(two, only, 1));
        assertTrue(WorldCondenserLayout.nextUnusedBiome(two, two, 2).isEmpty());
    }
    @Test void panelFitsA1280By720ViewportAtGuiScaleFour() {
        int width = WorldCondenserLayout.panelWidth(320);
        int height = WorldCondenserLayout.panelHeight(180);
        assertEquals(312, width);
        assertEquals(172, height);
        assertEquals(4, (320 - width) / 2);
        assertEquals(4, (180 - height) / 2);
        assertTrue(WorldCondenserLayout.compact(width, height));
    }

    @Test void normalViewportPreservesTheOriginalPanelSize() {
        assertEquals(420, WorldCondenserLayout.panelWidth(640));
        assertEquals(226, WorldCondenserLayout.panelHeight(360));
        assertFalse(WorldCondenserLayout.compact(420, 226));
    }

    @Test void tabsAndGraphColumnsStayInsideCompactContent() {
        int content = WorldCondenserLayout.contentWidth(312);
        int tab = WorldCondenserLayout.tabWidth(content);
        assertTrue(tab * 3 + 10 <= content);
        int previousRight = -1;
        for (int column = 0; column < 3; column++) {
            int nodeWidth = WorldCondenserLayout.graphNodeWidth(content, column, 120);
            int nodeX = WorldCondenserLayout.graphNodeX(content, column, nodeWidth);
            assertTrue(nodeX >= 0);
            assertTrue(nodeX + nodeWidth <= content);
            assertTrue(nodeX > previousRight);
            previousRight = nodeX + nodeWidth - 1;
        }
    }
}
