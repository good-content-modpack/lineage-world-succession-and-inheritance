package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.PrestigeContracts;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AxiomRequestOrderingTest {
    private AxiomView view(long epoch, long revision, long response, boolean loaded) {
        return new AxiomView(4, revision, true, !loaded, Set.of(), new CompoundTag(), "", "", Set.of(), new CompoundTag(),
                epoch, response, 2, loaded, "");
    }

    @Test void stateRepliesNeverReopenTheEditorAfterReturningToCondenser() {
        assertTrue(AxiomRequestOrdering.mayDispatchOpen(true, true));
        assertFalse(AxiomRequestOrdering.mayDispatchOpen(false, true)); // refresh or mutation response
        assertFalse(AxiomRequestOrdering.mayDispatchOpen(true, false)); // menu closed entirely
    }

    @Test void delayedRefreshCannotSettleAnEditEvenAtEqualRevision() {
        var atStart = view(1, 5, 10, true);
        var lateRefresh = view(1, 5, 11, true);
        assertTrue(AxiomRequestOrdering.accepts(atStart.basis(), 10, lateRefresh));
        assertFalse(AxiomRequestOrdering.settles(12, lateRefresh.response()));
        assertTrue(AxiomRequestOrdering.settles(12, view(1, 5, 12, true).response()));
        assertFalse(AxiomRequestOrdering.accepts(atStart.basis(), 12, lateRefresh));
    }

    @Test void failedLoadAtZeroRevisionIsDeliveredButNeverEnablesAnArchiveWrite() {
        var saved = view(1, 37, 10, true);
        var failed = view(0, 0, 11, false);
        assertTrue(AxiomRequestOrdering.accepts(saved.basis(), 10, failed));
        assertTrue(AxiomRequestOrdering.settles(11, failed.response()));
        assertFalse(AxiomRequestOrdering.canSaveArchive(saved.basis(), failed));
        assertTrue(AxiomRequestOrdering.canSaveArchive(saved.basis(), saved));
        assertFalse(AxiomRequestOrdering.canSaveArchive(saved.basis(), view(1, 38, 12, true)));
    }

    @Test void recreatedDraftCannotReuseItsZeroRevisionAndAnOldArchiveCannotOverwriteIt() {
        var before = view(1, 0, 10, true);
        var after = view(2, 0, 11, true);
        assertTrue(AxiomRequestOrdering.accepts(before.basis(), 10, after));
        assertFalse(AxiomRequestOrdering.currentDraft(before.basis(), 4, 2));
        assertTrue(AxiomRequestOrdering.currentDraft(after.basis(), 4, 2));
        assertFalse(AxiomRequestOrdering.canSaveArchive(before.basis(), after));
    }

    @Test void rateLimitDoesNotTreatTheLastRejectedAttemptAsAdmissionAndInvalidDraftTokenBindsExactBytes() {
        assertTrue(AxiomRequestOrdering.admitted(100, null));
        assertFalse(AxiomRequestOrdering.admitted(101, 100L));
        assertTrue(AxiomRequestOrdering.admitted(102, 100L));
        var lineage = new PrestigeContracts.Lineage("lineage-test", 4, 4);
        assertEquals("", WorldAxiomService.invalidDraftToken(AxiomContracts.encode(AxiomContracts.empty(lineage.lineageId(), 4, "world")), lineage, "world"));
        assertEquals("", WorldAxiomService.invalidDraftToken("{\"schema\":\"future\"}".getBytes(StandardCharsets.UTF_8), lineage, "world"));
        String invalid = WorldAxiomService.invalidDraftToken("{\"schema\":\"world_axioms_v1\"}".getBytes(StandardCharsets.UTF_8), lineage, "world");
        assertTrue(invalid.matches("[a-f0-9]{64}"));
        assertNotEquals(invalid, WorldAxiomService.invalidDraftToken("{\"schema\":\"world_axioms_v1\"}\n".getBytes(StandardCharsets.UTF_8), lineage, "world"));
    }
}
