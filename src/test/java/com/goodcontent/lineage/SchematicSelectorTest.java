package com.goodcontent.lineage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SchematicSelectorTest {
    @Test void publishedSelectionIsStableAcrossInsertionsAndRequiresReselectionAfterRemoval() {
        var selection = new SchematicSelector.Published();
        var initial = java.util.List.of("a", "b", "c");
        assertEquals(0, selection.resolve(initial));
        selection.move(initial, 1);
        assertEquals(2, selection.resolve(java.util.List.of("a", "aa", "b", "c")));
        assertEquals(0, selection.resolve(java.util.List.of("b", "c")));
        assertEquals(-1, selection.resolve(java.util.List.of("c")));
        assertEquals(-1, selection.resolve(java.util.List.of("c")));
        selection.move(java.util.List.of("c"), 1);
        assertEquals(0, selection.resolve(java.util.List.of("c")));
    }
    @Test
    void emptyAndSingletonSelectionsNeverProduceInvalidIndices() {
        assertEquals(0, SchematicSelector.clamp(9, 0));
        assertEquals(0, SchematicSelector.previous(0, 0));
        assertEquals(0, SchematicSelector.next(0, 0));
        assertFalse(SchematicSelector.canCycle(0));

        assertEquals(0, SchematicSelector.clamp(9, 1));
        assertEquals(0, SchematicSelector.previous(0, 1));
        assertEquals(0, SchematicSelector.next(0, 1));
        assertFalse(SchematicSelector.canCycle(1));
    }

    @Test
    void multiEntrySelectionsCycleInBothDirections() {
        assertEquals(2, SchematicSelector.previous(0, 3));
        assertEquals(0, SchematicSelector.next(2, 3));
        assertTrue(SchematicSelector.canCycle(3));
    }
}
