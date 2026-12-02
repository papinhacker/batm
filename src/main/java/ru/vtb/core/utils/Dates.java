package ru.vtb.core.utils;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.util.Locale;
import java.util.Objects;

/**
 * Текущее время и форматы дат на java.time (вместо joda-time и SimpleDateFormat).
 * <ul>
 *     <li>{@link #clock()} — источник времени; в офлайн-тестах подменяется фиксированным ({@link #setClock});</li>
 *     <li>{@link #formatter(String)} — шаблон в стиле SimpleDateFormat → DateTimeFormatter с тем же результатом
 *     форматирования; разбор строгий (вся строка, точная ширина полей, несуществующая дата — ошибка).</li>
 * </ul>
 * Поддерживаемые буквы шаблона: {@code yyyy yy MM dd HH mm ss S… z} (как в SimpleDateFormat), {@code '…'} и прочие
 * символы — литералы. Остальные буквы — IllegalArgumentException.
 */
public final class Dates {

    private static final Clock SYSTEM = Clock.systemDefaultZone();
    private static volatile Clock clock = SYSTEM;

    private Dates() {
    }

    /**
     * @return источник времени (по умолчанию — системные часы в зоне JVM по умолчанию)
     */
    public static Clock clock() {
        return clock;
    }

    /**
     * @return текущее время в зоне часов
     */
    public static ZonedDateTime now() {
        return ZonedDateTime.now(clock);
    }

    /** Только для офлайн-тестов фреймворка */
    public static void setClock(Clock fixed) {
        clock = Objects.requireNonNull(fixed);
    }

    /** Только для офлайн-тестов фреймворка */
    public static void resetClock() {
        clock = SYSTEM;
    }

    /**
     * @param pattern шаблон SimpleDateFormat
     * @return форматтер для вывода — результат как у SimpleDateFormat: {@code S…} — миллисекунды числом с минимальной
     * шириной ({@code SSS} = "007", {@code S} = "0" / "120"), {@code yyyy} — не короче 4 цифр
     */
    public static DateTimeFormatter formatter(String pattern) {
        return build(pattern, false);
    }

    /**
     * @param pattern шаблон SimpleDateFormat
     * @return строгий парсер: вся строка, точная ширина полей ({@code yyyy} — 4 цифры), несуществующая дата — ошибка;
     * {@code S…} — доля секунды из 1–9 цифр (".12" = 120 мс, ".123456" = 123456 мкс, как Timestamp.toString)
     */
    public static DateTimeFormatter parser(String pattern) {
        return build(pattern, true);
    }

    private static DateTimeFormatter build(String pattern, boolean parsing) {
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                int end = pattern.indexOf('\'', i + 1);
                if (end < 0) {
                    throw new IllegalArgumentException("Незакрытая кавычка в шаблоне даты '%s'".formatted(pattern));
                }
                builder.appendLiteral(end == i + 1 ? "'" : pattern.substring(i + 1, end));
                i = end + 1;
                continue;
            }
            if (!Character.isLetter(c)) {
                builder.appendLiteral(c);
                i++;
                continue;
            }
            int run = 1;
            while (i + run < pattern.length() && pattern.charAt(i + run) == c) {
                run++;
            }
            appendField(builder, pattern, c, run, parsing);
            i += run;
        }
        if (parsing) {
            // недостающие поля — как у SimpleDateFormat: 1970-01-01 00:00:00.000
            builder.parseDefaulting(ChronoField.YEAR, 1970)
                    .parseDefaulting(ChronoField.MONTH_OF_YEAR, 1)
                    .parseDefaulting(ChronoField.DAY_OF_MONTH, 1)
                    .parseDefaulting(ChronoField.HOUR_OF_DAY, 0)
                    .parseDefaulting(ChronoField.MINUTE_OF_HOUR, 0)
                    .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
                    .parseDefaulting(ChronoField.NANO_OF_SECOND, 0);
        }
        return builder.toFormatter(Locale.getDefault()).withResolverStyle(ResolverStyle.STRICT);
    }

    private static void appendField(DateTimeFormatterBuilder builder, String pattern, char letter, int run, boolean parsing) {
        switch (letter) {
            case 'y' -> {
                if (run == 2 && !parsing) {
                    // как SimpleDateFormat "yy": две последние цифры года (только вывод)
                    builder.appendValueReduced(ChronoField.YEAR, 2, 2, 2000);
                } else if (run == 4) {
                    if (parsing) {
                        builder.appendValue(ChronoField.YEAR, 4);
                    } else {
                        // вывод: не короче 4 цифр (год 73604 -> "73604")
                        builder.appendValue(ChronoField.YEAR, 4, 10, SignStyle.NOT_NEGATIVE);
                    }
                } else {
                    throw unsupported(pattern, letter, run);
                }
            }
            case 'M' -> twoDigits(builder, pattern, letter, run, ChronoField.MONTH_OF_YEAR);
            case 'd' -> twoDigits(builder, pattern, letter, run, ChronoField.DAY_OF_MONTH);
            case 'H' -> twoDigits(builder, pattern, letter, run, ChronoField.HOUR_OF_DAY);
            case 'm' -> twoDigits(builder, pattern, letter, run, ChronoField.MINUTE_OF_HOUR);
            case 's' -> twoDigits(builder, pattern, letter, run, ChronoField.SECOND_OF_MINUTE);
            case 'S' -> {
                if (parsing) {
                    builder.appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, false);
                } else {
                    // как SimpleDateFormat: миллисекунды числом, минимальная ширина = число букв
                    builder.appendValue(ChronoField.MILLI_OF_SECOND, run, 9, SignStyle.NOT_NEGATIVE);
                }
            }
            case 'z' -> {
                if (run > 3 || parsing) {
                    throw unsupported(pattern, letter, run);
                }
                builder.appendZoneText(TextStyle.SHORT);
            }
            default -> throw unsupported(pattern, letter, run);
        }
    }

    private static void twoDigits(DateTimeFormatterBuilder builder, String pattern, char letter, int run, ChronoField field) {
        if (run != 2) {
            throw unsupported(pattern, letter, run);
        }
        builder.appendValue(field, 2);
    }

    private static IllegalArgumentException unsupported(String pattern, char letter, int run) {
        return new IllegalArgumentException("Шаблон даты '%s': '%s' не поддерживается (поддерживаются yyyy yy MM dd HH mm ss S z)"
                .formatted(pattern, String.valueOf(letter).repeat(run)));
    }
}
