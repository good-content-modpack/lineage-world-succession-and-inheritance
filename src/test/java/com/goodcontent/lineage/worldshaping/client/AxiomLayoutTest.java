package com.goodcontent.lineage.worldshaping.client;

import com.goodcontent.lineage.worldshaping.AxiomCatalog;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Includes the dependency-free exhaustive geometry sweep in the ordinary JUnit suite. */
final class AxiomLayoutTest {
    @Test void allSupportedViewportsKeepIndependentNodesInsideTheirPanel() {
        AxiomLayoutPureTest.main(new String[0]);
    }

    @Test void wideAtlasHasOneTipPerActualBranch() {
        var layout = AxiomLayout.compute(854, 480, 0);
        int[] expectedTips = {3, 7, 11, 14, 18, 22};
        for (int branch = 0; branch < expectedTips.length; branch++) {
            assertEquals(layout.nodes().get(expectedTips[branch]).bounds(), AxiomLayout.branchTip(layout, branch));
            var caption = AxiomLayout.caption(layout, branch, 82, 9);
            assertTrue(caption.x() >= layout.map().x() && caption.right() <= layout.map().right());
        }
    }

    @Test void oversizedFontDoesNotHideOrRelocateSelectableNodes() {
        var layout = AxiomLayout.compute(854, 480, 0);
        int[] widths = new int[AxiomCatalog.nodes().size()];
        Arrays.fill(widths, 28);
        var normal = AxiomLayout.labels(layout, widths, 8);
        assertEquals(widths.length, normal.size());
        // Width fits the atlas box but can't fit around its icon rectangles.
        Arrays.fill(widths, layout.map().width() - 4);
        assertTrue(AxiomLayout.labels(layout, widths, 8).size() < normal.size());
        assertEquals(widths.length, layout.nodes().size());
        assertTrue(layout.nodes().stream().allMatch(node -> node.bounds().width() == 24));
        var resized = AxiomLayout.compute(1920, 1080, 0);
        Arrays.fill(widths, 28);
        assertEquals(widths.length, AxiomLayout.labels(resized, widths, 8).size());
    }
}
