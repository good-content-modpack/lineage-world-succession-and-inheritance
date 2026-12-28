package com.goodcontent.lineage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SchematicPlacementEvidenceTest {
    private static final ResourceLocation SOURCE = new ResourceLocation("minecraft", "stone");
    private static final ResourceLocation TARGET = new ResourceLocation("minecraft", "cobblestone");

    @Test void optionalSavedEvidenceRequiresDistinctValidIdsAndExactLaunchTarget() {
        var original = new SchematicPlacementEvidence(UUID.randomUUID(), UUID.randomUUID(), SOURCE, TARGET);
        var stored = original.toTag();
        assertEquals(original, SchematicPlacementEvidence.read(stored, TARGET));
        assertNull(SchematicPlacementEvidence.read(stored, SOURCE));
        for (var invalid : new String[] { "", "X:Y", "minecraft:", "cobblestone" }) {
            var malformed = stored.copy(); malformed.putString("source", invalid);
            assertNull(SchematicPlacementEvidence.read(malformed, TARGET));
        }
        CompoundTag wrongType = stored.copy(); wrongType.putInt("source", 1);
        assertNull(SchematicPlacementEvidence.read(wrongType, TARGET));
        stored.remove("source");
        assertNull(SchematicPlacementEvidence.read(stored, TARGET));
    }

    @Test void evidenceRequiresObservedChangeAndRightBlockNotExactLaunchProperties() {
        var evidence = new SchematicPlacementEvidence(UUID.randomUUID(), UUID.randomUUID(), SOURCE, TARGET);
        assertFalse(evidence.landed(false, TARGET));
        assertFalse(evidence.landed(true, SOURCE));
        assertTrue(evidence.landed(true, TARGET));
    }
}
