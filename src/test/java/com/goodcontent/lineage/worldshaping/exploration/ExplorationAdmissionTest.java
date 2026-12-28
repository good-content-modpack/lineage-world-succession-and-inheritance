package com.goodcontent.lineage.worldshaping.exploration;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

class ExplorationAdmissionTest {
    @Test void continuousFullSlicesRotateAndCancelledPlayerCostsNoProbes() {
        var queue = new LinkedHashMap<String, Integer>();
        queue.put("first", 1); queue.put("cancelled", 0); queue.put("second", 1);
        var order = new ArrayList<String>();
        for (int tick = 0; tick < 4; tick++) {
            assertEquals(2048, ExplorationAdmission.surveyTick(queue, 2048, (player, eligible, remaining) -> {
                order.add(player);
                return new ExplorationAdmission.Slice(eligible == 0 ? 0 : remaining, eligible == 0);
            }));
        }
        assertEquals(List.of("first", "cancelled", "second", "first", "second"), order);
        assertFalse(queue.containsKey("cancelled"));
    }

    @Test void completionPassesOnlyUnspentBudgetToNextActor() {
        var queue = new LinkedHashMap<String, Integer>();
        queue.put("done", 4); queue.put("active", 29);
        assertEquals(20, ExplorationAdmission.surveyTick(queue, 20, (id, cost, available) ->
                new ExplorationAdmission.Slice(Math.min(cost, available), cost <= available)));
        assertEquals(List.of("active"), new ArrayList<>(queue.keySet()));
    }

    @Test void densePlacementSearchIsTickSlicedAndCooperative() {
        var origin = new ChunkPos(-50, 11);
        var at = origin.getMiddleBlockPosition(64);
        var results = new LinkedHashMap<String, BoundedStructureSearch.Cursor<ChunkPos>>();
        var ready = new ArrayList<String>();
        var cells = new AtomicInteger(); var locates = new AtomicInteger();
        for (String name : List.of("actor-a", "actor-b", "actor-c")) {
            results.put(name, new BoundedStructureSearch.Cursor<>(at, 1, (x, z) -> {
                cells.incrementAndGet(); return new ChunkPos(x, z);
            }, pos -> {
                locates.incrementAndGet(); return pos;
            }));
        }
        int visited = 0;
        for (int tick = 0; tick < 300 && !results.isEmpty(); tick++) {
            cells.set(0); locates.set(0);
            var used = ExplorationAdmission.surveyTick(results, 2, (player, search, ignored) -> {
                var spent = search.step(128, 1);
                assertTrue(spent.cells() <= 128 && spent.locates() <= 1);
                if (search.complete()) { assertEquals(origin, search.result()); ready.add(player); }
                return new ExplorationAdmission.Slice(1, search.complete());
            });
            assertTrue(used <= 2 && cells.get() <= 256 && locates.get() <= 2);
            visited += cells.get();
        }
        assertEquals(List.of("actor-a", "actor-b", "actor-c"), ready);
        assertEquals(3 * 129 * 129, visited);
        assertTrue(BoundedStructureSearch.within(origin.x, origin.z, origin.x - 64, origin.z + 64));
        assertFalse(BoundedStructureSearch.within(origin.x, origin.z, origin.x - 65, origin.z));
    }

    @Test void admissionSurvivesReconnectAndExpiresInOrder() {
        var deadlines = new ExplorationAdmission.Deadlines<UUID>(200);
        UUID player = UUID.randomUUID(); UUID later = UUID.randomUUID();
        assertTrue(deadlines.admit(player, 100));
        assertTrue(deadlines.admit(later, 170));
        assertFalse(deadlines.admit(UUID.fromString(player.toString()), 299));
        assertEquals(1, deadlines.remaining(player, 299));
        assertEquals(0, deadlines.remaining(player, 300));
        deadlines.expire(300);
        assertEquals(1, deadlines.size());
        assertTrue(deadlines.admit(player, 300));
        deadlines.expire(500);
        assertEquals(0, deadlines.size());
    }

    @Test void surfaceRangeUsesCurrentViewerAndInclusiveHorizontalAndVerticalLimits() {
        var origin = new BlockPos(-100, 50, 200);
        var edge = origin.offset(16, 4, 0);
        assertTrue(ExplorationAdmission.inSurfaceRange(origin, edge));
        assertTrue(ExplorationAdmission.inSurfaceRange(origin, origin.offset(0, -4, -16)));
        assertFalse(ExplorationAdmission.inSurfaceRange(origin.offset(-1, 0, 0), edge));
        assertFalse(ExplorationAdmission.inSurfaceRange(origin.offset(0, -1, 0), edge));
        assertFalse(ExplorationAdmission.inSurfaceRange(origin, origin.offset(16, 0, 1)));
    }

    @Test void completedDiscoveriesNeverInvokeStructureReadsAndUnavailableChecksCanBeRetried() {
        var discoveries = new ExplorationDiscoveries();
        discoveries.recordEntry("minecraft:mansion");
        var reads = new AtomicInteger();
        assertFalse(discoveries.recordMissing(id -> {
            assertNotEquals("minecraft:mansion", id);
            reads.incrementAndGet();
            return ExplorationDiscoveries.OptionalEntry.UNAVAILABLE;
        }));
        assertEquals(3, reads.get());
        assertTrue(discoveries.recordMissing(id -> ExplorationDiscoveries.OptionalEntry.INSIDE));
        assertTrue(discoveries.complete());
        assertTrue(discoveries.recordMissing(id -> fail("already recorded: " + id)));
    }
}
