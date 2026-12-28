package com.goodcontent.lineage.worldshaping.exploration;

import java.util.LinkedHashMap;
import java.util.Map;

final class ExplorationAdmission {
    private ExplorationAdmission() {}

    record Slice(int probes, boolean complete) {}

    static boolean inSurfaceRange(net.minecraft.core.BlockPos viewer, net.minecraft.core.BlockPos sample) {
        long dx = (long) sample.getX() - viewer.getX(), dz = (long) sample.getZ() - viewer.getZ();
        return Math.abs((long) sample.getY() - viewer.getY()) <= 4
                && Math.abs(dx) <= 16 && Math.abs(dz) <= 16 && dx * dx + dz * dz <= 256;
    }

    /** Removes completed or cancelled work, and puts unfinished rows behind other waiting players. */
    static <K, V> int surveyTick(LinkedHashMap<K, V> pending, int budget, SliceRunner<K, V> run) {
        int used = 0;
        int entries = pending.size();
        while (entries-- > 0 && used < budget && !pending.isEmpty()) {
            Map.Entry<K, V> first = pending.entrySet().iterator().next();
            K key = first.getKey(); V value = first.getValue();
            pending.remove(key);
            Slice result = run.apply(key, value, budget - used);
            if (result.probes() < 0 || result.probes() > budget - used)
                throw new IllegalStateException("Survey exceeded its admitted probe budget");
            used += result.probes();
            if (!result.complete()) pending.put(key, value);
        }
        return used;
    }

    @FunctionalInterface interface SliceRunner<K, V> { Slice apply(K key, V value, int remaining); }

    static final class Deadlines<K> {
        // The expiration duration is fixed, so admissions (and therefore deadlines) are monotone.
        private final long duration;
        private final LinkedHashMap<K, Long> next = new LinkedHashMap<>();
        Deadlines(long duration) { if (duration <= 0) throw new IllegalArgumentException("duration"); this.duration = duration; }
        boolean admit(K key, long now) {
            expire(now);
            if (remaining(key, now) > 0) return false;
            next.put(key, now + duration);
            return true;
        }
        long remaining(K key, long now) {
            Long deadline = next.get(key);
            return deadline == null ? 0 : Math.max(0, deadline - now);
        }
        void expire(long now) {
            var it = next.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue() > now) break;
                it.remove();
            }
        }
        int size() { return next.size(); }
    }
}
