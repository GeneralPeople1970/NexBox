package com.nexbox.core.utils;

import java.util.ArrayList;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Owns a single periodic task exactly while subscribers exist. Values are registration tokens. */
public final class ActiveSubscriptions<K, V> {
    private final Map<K, V> entries = new LinkedHashMap<>();
    private final Supplier<Runnable> start;
    private Runnable cancel;

    public ActiveSubscriptions(Supplier<Runnable> start) {
        this.start = start;
    }

    public synchronized boolean add(K key, V value) {
        if (entries.containsKey(key)) return false;
        entries.put(key, value);
        try {
            if (cancel == null) cancel = start.get();
        } catch (RuntimeException error) {
            entries.remove(key);
            throw error;
        }
        return true;
    }

    public synchronized V remove(K key) {
        V previous = entries.remove(key);
        stopIfEmpty();
        return previous;
    }

    public synchronized boolean remove(K key, V expected) {
        if (entries.get(key) != expected) return false;
        entries.remove(key);
        stopIfEmpty();
        return true;
    }

    public synchronized List<V> removeMatching(Predicate<V> predicate) {
        List<V> removed = new ArrayList<>();
        entries.entrySet().removeIf(entry -> {
            if (!predicate.test(entry.getValue())) return false;
            removed.add(entry.getValue());
            return true;
        });
        stopIfEmpty();
        return removed;
    }

    public synchronized boolean isCurrent(K key, V value) {
        return entries.get(key) == value;
    }

    public synchronized List<Map.Entry<K, V>> snapshot() {
        List<Map.Entry<K, V>> copy = new ArrayList<>(entries.size());
        entries.forEach((key, value) -> copy.add(new AbstractMap.SimpleImmutableEntry<>(key, value)));
        return copy;
    }

    private void stopIfEmpty() {
        if (entries.isEmpty() && cancel != null) {
            cancel.run();
            cancel = null;
        }
    }
}
