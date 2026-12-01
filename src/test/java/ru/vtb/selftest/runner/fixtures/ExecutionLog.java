package ru.vtb.selftest.runner.fixtures;

import java.util.ArrayList;
import java.util.List;

/** Порядок фактического выполнения методов фикстур во вложенном запуске TestNG. */
public final class ExecutionLog {

    private static final List<String> EXECUTED = new ArrayList<>();

    private ExecutionLog() {
    }

    public static synchronized void record(String id) {
        EXECUTED.add(id);
    }

    public static synchronized List<String> executed() {
        return List.copyOf(EXECUTED);
    }

    public static synchronized void clear() {
        EXECUTED.clear();
    }
}
