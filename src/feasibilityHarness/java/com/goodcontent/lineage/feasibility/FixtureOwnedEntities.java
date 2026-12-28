package com.goodcontent.lineage.feasibility;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Identity ownership survives movement outside a fixture's geometry. */
public final class FixtureOwnedEntities<T> {
    private final Set<T> owned = Collections.newSetFromMap(new IdentityHashMap<>());
    public void add(T entity) { if (entity != null) owned.add(entity); }
    public List<T> snapshot() { return List.copyOf(owned); }
}
