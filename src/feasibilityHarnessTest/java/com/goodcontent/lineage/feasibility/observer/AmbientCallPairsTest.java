package com.goodcontent.lineage.feasibility.observer;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class AmbientCallPairsTest {
    @Test void missingHeatReturnCannotContaminateStandaloneWindOrLaterHeat() {
        var observed = new AmbientCallPairs();
        for (int i = 0; i < 12; i++) assertTrue(observed.head(0, 1, i, i)); // No matching return.
        assertTrue(observed.head(1, 1, 20, 1));
        assertEquals(new AmbientCallPairs.Call(20, 1), observed.returned(1, 1));
        assertTrue(observed.head(0, 1, 21, 2));
        assertEquals(new AmbientCallPairs.Call(21, 2), observed.returned(0, 1));
        assertNull(observed.returned(0, 1));
    }

    @Test void unwoundNestedCallIsNotPairedWithOuterReturn() {
        var observed = new AmbientCallPairs();
        assertTrue(observed.head(0, 1, 3, 1));
        assertTrue(observed.head(0, 2, 4, 2));
        assertEquals(new AmbientCallPairs.Call(3, 1), observed.returned(0, 1));
        assertNull(observed.returned(0, 2));
        assertFalse(observed.head(0, 5, 5, 3));
    }
}
