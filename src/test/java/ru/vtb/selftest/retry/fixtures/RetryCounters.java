package ru.vtb.selftest.retry.fixtures;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Сколько раз вызван каждый метод фикстур во вложенном запуске TestNG. */
public final class RetryCounters {

    private static final Map<String, AtomicInteger> CALLS = new ConcurrentHashMap<>();

    private RetryCounters() {
    }

    /** @return номер вызова (1, 2, ...) */
    public static int call(String id) {
        return CALLS.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
    }

    public static int calls(String id) {
        AtomicInteger counter = CALLS.get(id);
        return counter == null ? 0 : counter.get();
    }

    public static void clear() {
        CALLS.clear();
    }
}
