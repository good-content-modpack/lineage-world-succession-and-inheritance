package com.goodcontent.lineage;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/** Server-thread menu state; a rejected interaction does not extend the cooldown. */
final class CondenserInteractionState<K, V> {
    private final Map<K, V> cached = new WeakHashMap<>();
    V get(K key) { return cached.get(key); }
    void put(K key, V value) { cached.put(key, value); }
    void invalidate(Predicate<K> belongsToScope) { cached.keySet().removeIf(belongsToScope); }

    static <T> boolean admit(Map<T, Long> lastAccepted, T key, long now, long interval) {
        Long previous = lastAccepted.get(key);
        if (previous != null && now >= previous && now - previous < interval) return false;
        lastAccepted.put(key, now);
        return true;
    }

    static boolean matches(int menu, Object pos, Object view, int currentMenu, Object currentPos, Object currentView) {
        return menu == currentMenu && pos.equals(currentPos) && view.equals(currentView);
    }

    static boolean reportsAccess(boolean operator, boolean newPhysicalMenu) {
        return operator && newPhysicalMenu;
    }
}
