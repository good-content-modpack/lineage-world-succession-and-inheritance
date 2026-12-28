package com.goodcontent.lineage.worldshaping.exploration;

import com.mojang.datafixers.util.Pair;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/** Vanilla locate radius counts placement cells. Admit real chunks, then visit nearest first. */
final class BoundedStructureSearch {
    private BoundedStructureSearch() {}
    private static final int RADIUS = 64;

    static boolean within(int originX, int originZ, int x, int z) {
        return Math.abs((long) x - originX) <= RADIUS && Math.abs((long) z - originZ) <= RADIUS;
    }

    static Cursor<Pair<BlockPos, Holder<Structure>>> begin(ServerLevel level, Holder<Structure> structure, BlockPos origin) {
        var source = level.getChunkSource(); var state = source.getGeneratorState();
        var placements = state.getPlacementsForStructure(structure);
        if (placements.isEmpty()) return null;
        if (placements.size() != 1 || !(placements.get(0) instanceof RandomSpreadStructurePlacement placement))
            throw new IllegalStateException("Unsupported native structure placement; bounded locate refused");
        ChunkPos from = new ChunkPos(origin);
        return new Cursor<>(origin, placement.spacing(), (x, z) -> {
            ChunkPos pos = placement.getPotentialStructureChunk(level.getSeed(), x, z);
            return within(from.x, from.z, pos.x, pos.z) && placement.isStructureChunk(state, pos.x, pos.z) ? pos : null;
        }, candidate -> {
            // Radius zero checks only the admitted native placement cell.
            var result = source.getGenerator().findNearestMapStructure(level, HolderSet.direct(structure),
                    candidate.getMiddleBlockPosition(origin.getY()), 0, false);
            if (result == null) return null;
            ChunkPos found = new ChunkPos(result.getFirst());
            return within(from.x, from.z, found.x, found.z) ? result : null;
        });
    }

    @FunctionalInterface interface CandidateReader { ChunkPos read(int chunkX, int chunkZ); }
    record Spent(int cells, int locates) {}

    static final class Cursor<R> {
        private final int minZ, maxZ, maxX, spacing;
        private final ChunkPos from;
        private final CandidateReader candidate;
        private final Function<ChunkPos, R> locate;
        private final PriorityQueue<ChunkPos> admitted;
        private int cellX, cellZ;
        private boolean scanning = true;
        private boolean complete;
        private R result;

        Cursor(BlockPos origin, int spacing, CandidateReader reader, Function<ChunkPos, R> locate) {
            if (spacing <= 0) throw new IllegalArgumentException("Invalid placement cell spacing");
            from = new ChunkPos(origin);
            this.spacing = spacing; this.candidate = reader; this.locate = locate;
            cellX = Math.floorDiv(from.x - RADIUS, spacing); maxX = Math.floorDiv(from.x + RADIUS, spacing);
            cellZ = minZ = Math.floorDiv(from.z - RADIUS, spacing); maxZ = Math.floorDiv(from.z + RADIUS, spacing);
            admitted = new PriorityQueue<>(Comparator.<ChunkPos>comparingDouble(
                    p -> p.getMiddleBlockPosition(origin.getY()).distSqr(origin)).thenComparingInt(p -> p.x).thenComparingInt(p -> p.z));
        }

        Spent step(int cellBudget, int locateBudget) {
            if (cellBudget < 0 || locateBudget < 0) throw new IllegalArgumentException("Negative search allowance");
            int cells = 0, locates = 0;
            while (scanning && cells < cellBudget) {
                cells++;
                ChunkPos next = candidate.read(cellX * spacing, cellZ * spacing);
                if (next != null && within(from.x, from.z, next.x, next.z)) admitted.add(next);
                if (cellZ == maxZ) {
                    if (cellX == maxX) scanning = false;
                    else { cellX++; cellZ = minZ; }
                } else cellZ++;
            }
            while (!complete && !scanning && !admitted.isEmpty() && locates < locateBudget) {
                locates++;
                result = locate.apply(admitted.remove());
                if (result != null) complete = true;
            }
            if (!scanning && admitted.isEmpty()) complete = true;
            return new Spent(cells, locates);
        }

        boolean complete() { return complete; }
        R result() { if (!complete) throw new IllegalStateException("Search is not complete"); return result; }
    }
}
