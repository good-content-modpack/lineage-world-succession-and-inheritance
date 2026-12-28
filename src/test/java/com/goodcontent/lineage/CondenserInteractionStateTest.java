package com.goodcontent.lineage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class CondenserInteractionStateTest {
    @Test void rejectedRetryNeverPostponesTheNextOpening() {
        var attempts = new HashMap<String, Long>();
        assertTrue(CondenserInteractionState.admit(attempts, "player", 0, 10));
        assertFalse(CondenserInteractionState.admit(attempts, "player", 5, 10));
        assertEquals(0L, attempts.get("player"));
        assertTrue(CondenserInteractionState.admit(attempts, "player", 10, 10));
        assertFalse(CondenserInteractionState.reportsAccess(false, true));
        assertFalse(CondenserInteractionState.reportsAccess(true, false));
        assertTrue(CondenserInteractionState.reportsAccess(true, true));
    }

    @Test void sharedMutationInvalidatesBothViewersButNotAnotherServer() {
        record Viewer(String server, String name) {}
        var cache = new CondenserInteractionState<Viewer, String>();
        var a = new Viewer("server-a", "first");
        var b = new Viewer("server-a", "second");
        var c = new Viewer("server-b", "other");
        cache.put(a, "slice-before-mutation"); cache.put(b, "slice-before-mutation"); cache.put(c, "unrelated-view");
        cache.invalidate(viewer -> viewer.server().equals("server-a"));
        assertNull(cache.get(a)); assertNull(cache.get(b));
        assertEquals("unrelated-view", cache.get(c));
    }

    @Test void priorTabOrMenuCannotDriveTheOpenScreen() {
        var pos = new BlockPos(1, 2, 3);
        assertFalse(CondenserInteractionState.matches(5, pos, "RESET", 5, pos, "LIBRARY"));
        assertFalse(CondenserInteractionState.matches(4, pos, "RESET", 5, pos, "RESET"));
        assertFalse(CondenserInteractionState.matches(5, pos, "RESET", 5, BlockPos.ZERO, "RESET"));
        assertTrue(CondenserInteractionState.matches(5, pos, "RESET", 5, pos, "RESET"));
        assertFalse(WorldCondenserAccess.canEditDraft(false, false, "draft"));
        assertFalse(WorldCondenserAccess.canCommit(false, false, "staged"));
        assertFalse(WorldCondenserAccess.canEditDraft(true, true, "draft"));
        assertTrue(WorldCondenserAccess.canEditDraft(true, false, "draft"));
    }

    @Test void chamberVisualFollowsOnlyTheOwnedStageOrigin() {
        SchematicannonSubstitutionsTest.bootstrapMinecraft();
        var pos = new BlockPos(1, 2, 3);
        var origin = new CondenserStageVisual.Origin(Level.OVERWORLD, pos);
        assertTrue(CondenserStageVisual.matches(origin, Level.OVERWORLD, pos));
        assertFalse(CondenserStageVisual.matches(origin, Level.NETHER, pos));
        assertFalse(CondenserStageVisual.matches(origin, Level.OVERWORLD, pos.above()));
        assertFalse(CondenserStageVisual.matches(null, Level.OVERWORLD, pos));
    }
}
