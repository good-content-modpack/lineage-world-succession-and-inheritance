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

    @Test void shortConfigurableInspectorReservesScrollableTextBelowTheStatusHeader() {
        for (int width : new int[]{320, 640}) for (int height = 230; height <= 252; height++) {
            var layout = AxiomLayout.compute(width, height, 0);
            var body = AxiomLayout.inspectorText(layout, 1, true);
            assertTrue(body.body().height() >= 11);
            assertTrue(body.body().bottom() < layout.detail().bottom() - 51);
            var status = AxiomLayout.statusRow(layout);
            assertFalse(AxiomLayout.overlaps(status, body.body()));
            assertTrue(status.bottom() <= layout.map().y());
            assertTrue(status.bottom() < height - 31);
        }
        assertTrue(AxiomLayout.inspectorText(AxiomLayout.compute(640, 240, 0), 1, true).scrollHeader());
    }

    @Test void claimPickersStartFromLivingWorldNotNextDraft() {
        var active = new net.minecraft.nbt.CompoundTag();
        var font = new net.minecraft.nbt.CompoundTag(); font.putString("currency", "tempo"); active.put("font_atlas", font);
        var draft = new net.minecraft.nbt.CompoundTag();
        var next = new net.minecraft.nbt.CompoundTag(); next.putString("currency", "impact"); draft.put("font_atlas", next);
        var view = new com.goodcontent.lineage.worldshaping.AxiomView(4, 0, true, false,
                java.util.Set.of("font_atlas"), draft, "", "", java.util.Set.of("font_atlas"), active);
        assertEquals("tempo", WorldAxiomScreen.defaultClaim(view, "font_atlas", "currency", new String[] {"tempo", "renewal", "impact"}));
        assertEquals("monument", WorldAxiomScreen.defaultClaim(view, "cartographers_memory", "kind", new String[] {"monument", "fortress"}));
    }

    @Test void oversizedFontDoesNotHideOrRelocateSelectableNodes() {
        var layout = AxiomLayout.compute(854, 480, 0);
        int[] widths = new int[AxiomCatalog.nodes().size()];
        Arrays.fill(widths, 28);
        var normal = AxiomLayout.labels(layout, widths, 8);
        assertEquals(widths.length, normal.size());
        widths[0] = 5000;
        var oversized = AxiomLayout.labels(layout, widths, 8);
        assertFalse(oversized.stream().anyMatch(label -> label.index() == 0));
        assertTrue(oversized.stream().allMatch(label -> label.bounds().width() == widths[label.index()]
                && label.bounds().right() <= layout.map().right()));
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
