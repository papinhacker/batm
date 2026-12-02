package ru.vtb.core.utils;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Имена B2L-файлов, выданные в этом прогоне (JVM). Имя = маска + префикс (01–05, 21–25) + "." + день года (ДДД):
 * 10 имён на маску в день. Файл с уже загружавшимся именем сервис игнорирует (и удаляет через 30 минут), поэтому
 * одно имя в прогоне не выдаётся дважды. Повторы с предыдущими прогонами этого дня не отслеживаются.
 * Потокобезопасен.
 */
public final class B2LFileNameRegistry {

    /** Префиксы имени: 01–05 и 21–25 (06 и 26 не выдаются) */
    public static final List<String> PREFIXES = List.of("01", "02", "03", "04", "05", "21", "22", "23", "24", "25");

    private final Set<String> issued = new HashSet<>();

    /**
     * @param mask           маска (B2LMask.getName())
     * @param pickedDay      случайно выбранный день года из [1, todayDayOfYear]
     * @param todayDayOfYear сегодняшний день года
     * @return новое, ещё не выданное имя: на выбранный день, а если на нём все 10 имён заняты — на случайный
     * другой день из [1, todayDayOfYear], где у маски есть свободные имена
     * @throws IllegalStateException свободных имён у маски не осталось ни на один день
     */
    public synchronized String next(String mask, int pickedDay, int todayDayOfYear) {
        int day = pickedDay;
        List<String> free = freePrefixes(mask, day);
        if (free.isEmpty()) {
            List<Integer> daysWithFreeNames = new ArrayList<>();
            for (int d = 1; d <= todayDayOfYear; d++) {
                if (!freePrefixes(mask, d).isEmpty()) {
                    daysWithFreeNames.add(d);
                }
            }
            if (daysWithFreeNames.isEmpty()) {
                throw new IllegalStateException("для маски %s на день %s использованы все %d имён"
                        .formatted(mask, dayString(pickedDay), PREFIXES.size()));
            }
            day = daysWithFreeNames.get(ThreadLocalRandom.current().nextInt(daysWithFreeNames.size()));
            free = freePrefixes(mask, day);
        }
        String name = name(mask, free.get(ThreadLocalRandom.current().nextInt(free.size())), day);
        issued.add(name);
        return name;
    }

    /**
     * Регистрирует имя, заданное явно (маска + postfix): генератор его больше не выдаст.
     *
     * @throws IllegalStateException это имя уже выдано в прогоне
     */
    public synchronized void register(String name) {
        if (!issued.add(name)) {
            throw new IllegalStateException("имя B2L-файла '%s' уже выдано в этом прогоне: файл с повторным именем сервис игнорирует"
                    .formatted(name));
        }
    }

    /** Только для офлайн-тестов фреймворка */
    public synchronized void reset() {
        issued.clear();
    }

    private List<String> freePrefixes(String mask, int day) {
        List<String> free = new ArrayList<>();
        for (String prefix : PREFIXES) {
            if (!issued.contains(name(mask, prefix, day))) {
                free.add(prefix);
            }
        }
        return free;
    }

    private static String name(String mask, String prefix, int day) {
        return mask + prefix + "." + dayString(day);
    }

    private static String dayString(int day) {
        return "%03d".formatted(day);
    }
}
