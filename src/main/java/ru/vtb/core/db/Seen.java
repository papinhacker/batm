package ru.vtb.core.db;

import java.util.List;

/**
 * Результат {@link BaseRepository#await}: запись в ожидаемом состоянии и все различающиеся состояния,
 * увиденные за время ожидания (последнее — {@code last}).
 */
public record Seen<T>(T last, List<T> history) {

    public Seen {
        history = List.copyOf(history);
    }
}
