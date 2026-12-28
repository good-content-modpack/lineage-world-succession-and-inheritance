package com.goodcontent.lineage;

final class SchematicSelector {
    private SchematicSelector() {}

    static int clamp(int index, int size) {
        return size <= 0 ? 0 : Math.max(0, Math.min(index, size - 1));
    }

    static int previous(int index, int size) {
        return size <= 1 ? clamp(index, size) : Math.floorMod(index - 1, size);
    }

    static int next(int index, int size) {
        return size <= 1 ? clamp(index, size) : (index + 1) % size;
    }

    static boolean canCycle(int size) {
        return size > 1;
    }

    static final class Published {
        private String id;
        private boolean initialized;

        int resolve(java.util.List<String> ids) {
            if (!initialized && !ids.isEmpty()) { id = ids.get(0); initialized = true; }
            int index = id == null ? -1 : ids.indexOf(id);
            if (index < 0) id = null; // removal needs an explicit new selection, even if one row remains
            return index;
        }

        void move(java.util.List<String> ids, int direction) {
            if (ids.isEmpty()) return;
            int index = resolve(ids);
            int next = index < 0 ? (direction > 0 ? 0 : ids.size() - 1) : Math.floorMod(index + direction, ids.size());
            id = ids.get(next);
            initialized = true;
        }
    }
}
