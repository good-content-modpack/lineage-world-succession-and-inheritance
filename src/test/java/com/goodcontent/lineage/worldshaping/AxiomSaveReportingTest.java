package com.goodcontent.lineage.worldshaping;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AxiomSaveReportingTest {
    @Test void unknownResponseRetainsTheNeedToVerifyAfterASuccessfulMutation(@TempDir Path temp) throws Exception {
        Path persisted = Files.writeString(temp.resolve("draft"), "new committed revision");
        var unavailable = AxiomView.loadResponse(() -> { throw new IOException("readback failed"); },
                summary -> new AxiomView(0, 0, false, true, Set.of(), new CompoundTag(), summary,
                        "No data", Set.of(), new CompoundTag(), 0, 0, 3, false, ""));
        var view = unavailable.responding(23, 3, unavailable.error());
        assertEquals("new committed revision", Files.readString(persisted));
        assertTrue(view.error().contains("readback failed"));
        assertFalse(view.loaded());
        assertTrue(view.error().contains("may have applied"));
        assertTrue(view.error().contains("Refresh to verify before retrying"));
        assertTrue(AxiomRequestOrdering.settles(23, view.response()));
    }

    @Test void recoverySaveFailureIsSuppressedWithoutReplacingThePrimaryError() {
        var primary = new IllegalStateException("initial policy failed");
        var recovery = new IllegalArgumentException("recovery threw");
        AxiomSavedDataWriter.recoverNativeSave(primary, () -> { throw recovery; });
        AxiomSavedDataWriter.recoverNativeSave(primary, () -> false);
        AxiomSavedDataWriter.recoverNativeSave(primary, () -> { throw primary; });
        AxiomSavedDataWriter.recoverNativeSave(primary, () -> true);
        assertEquals("initial policy failed", primary.getMessage());
        assertEquals(2, primary.getSuppressed().length);
        assertSame(recovery, primary.getSuppressed()[0]);
        assertTrue(primary.getSuppressed()[1].getMessage().contains("did not complete"));
    }

    @Test void unavailableSavedSelectionIsNotReportedActiveOrRemoved() {
        var build = new AxiomContracts.Build("committed", "lineage-test", 5, 3, "tx", "world",
                Set.of("communal_archive", "celestial_almanac"), Map.of(), Map.of(), Map.of());
        var preserved = AxiomContracts.decode(AxiomContracts.encode(build));
        assertEquals("World Axioms generation=6 transaction=tx active=communal_archive unavailable=celestial_almanac",
                WorldAxiomLifecycle.status(preserved, "communal_archive"::equals));
        assertEquals(build, preserved);
    }
}
