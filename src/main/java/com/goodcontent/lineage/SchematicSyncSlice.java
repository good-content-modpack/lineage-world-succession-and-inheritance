package com.goodcontent.lineage;

import java.util.LinkedHashMap;
import java.util.function.BiPredicate;

/** One global round-robin slice; all attempted entries count, including failures. */
final class SchematicSyncSlice {
    static <K, V> void drain(LinkedHashMap<K, V> batches, int budget, BiPredicate<K, V> keep) {
        for (int remaining = budget; remaining > 0 && !batches.isEmpty(); remaining--) {
            var iterator = batches.entrySet().iterator();
            var batch = iterator.next();
            K key = batch.getKey();
            V value = batch.getValue();
            iterator.remove();
            if (keep.test(key, value)) batches.put(key, value);
        }
    }

    private SchematicSyncSlice() {}
}
