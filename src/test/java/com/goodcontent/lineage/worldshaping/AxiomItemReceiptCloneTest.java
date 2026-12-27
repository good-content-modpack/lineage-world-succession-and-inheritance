package com.goodcontent.lineage.worldshaping;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AxiomItemReceiptCloneTest {
    @Test void confirmedPlayerDeliveryRemainsMonotonicAcrossCloneWithoutSharingNbt() {
        CompoundTag original = new CompoundTag(), replacement = new CompoundTag();
        var oldMarkers = new CompoundTag();
        oldMarkers.putBoolean("tx/seed_covenant", true);
        oldMarkers.putBoolean("tx/unrelated_false", false);
        original.put("WorldAxiomClaims", oldMarkers);
        original.putString("unrelated", "do not clone");
        var current = new CompoundTag();
        current.putBoolean("tx/seed_covenant", false);
        current.putBoolean("prior/patient_hive", true);
        replacement.put("WorldAxiomClaims", current);
        replacement.putString("unrelated", "replacement state");

        AxiomClaims.copyItemReceipts(original, replacement);
        var copied = replacement.getCompound("WorldAxiomClaims");
        assertTrue(copied.getBoolean("tx/seed_covenant"));
        assertTrue(copied.getBoolean("prior/patient_hive"));
        assertFalse(copied.contains("tx/unrelated_false"));
        assertEquals("replacement state", replacement.getString("unrelated"));
        copied.remove("tx/seed_covenant");
        assertTrue(oldMarkers.getBoolean("tx/seed_covenant"));
    }
}
