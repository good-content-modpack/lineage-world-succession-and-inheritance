package com.goodcontent.lineage.worldshaping.inheritance;

import com.accbdd.complicated_bees.bees.GeneticHelper;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BeeInheritanceBoundaryTest {
    @Test void incompleteItemsDoNotReachNativeGenomeDecodeOrHideAnExactInventoryMatch() {
        var incomplete = new CompoundTag();
        incomplete.putString(GeneticHelper.CHROMOSOME_A, "wrong type");
        assertThrows(IllegalArgumentException.class, () -> BeeInheritance.captureGenome(incomplete));
        var primary = new CompoundTag(); primary.putInt("fixture", 1);
        var secondary = new CompoundTag(); secondary.putInt("fixture", 2);
        var verified = new CompoundTag(); verified.put("primary", primary); verified.put("secondary", secondary);
        var match = new CompoundTag();
        match.put(GeneticHelper.CHROMOSOME_A, primary.copy()); match.put(GeneticHelper.CHROMOSOME_B, secondary.copy());
        match.putString("not_part_of_genome", "preserve in source item only");
        assertFalse(BeeInheritance.matchesGenome(incomplete, verified));
        assertTrue(BeeInheritance.matchesGenome(match, verified));
        match.getCompound(GeneticHelper.CHROMOSOME_B).putInt("fixture", 3);
        assertFalse(BeeInheritance.matchesGenome(match, verified));
    }

    @Test void pinnedFertilityRequiresAnIntegerWithinAuthoredBroodRange() {
        var gene = new CompoundTag();
        for (int nativeCount : new int[] {1, 2, 3, 4}) {
            gene.putInt("data", nativeCount);
            assertDoesNotThrow(() -> BeeInheritance.validateFertility(gene));
        }
        for (int invalid : new int[] {-1, 0, 5, 100_000}) {
            gene.putInt("data", invalid);
            assertThrows(IllegalArgumentException.class, () -> BeeInheritance.validateFertility(gene));
        }
        gene.putLong("data", 2);
        assertThrows(IllegalArgumentException.class, () -> BeeInheritance.validateFertility(gene));
    }

    @Test void maliciouslyNestedSimulatedGeneDataIsRejectedBeforeNativeParsing() {
        var enclosing = new CompoundTag();
        var cursor = enclosing;
        for (int i = 0; i < 20; i++) {
            var child = new CompoundTag(); cursor.put("nested", child); cursor = child;
        }
        assertThrows(IllegalArgumentException.class, () -> BeeInheritance.bounded(enclosing, 0));
    }
}
