package ru.vtb.selftest;

import org.testng.annotations.AfterMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;
import ru.vtb.api.tests.batm_acc.BatmAccTests;
import ru.vtb.api.tests.batm_zod.BatmZodTests;
import ru.vtb.api.tests.single_thread.BatmClearingSingleThreadTests;
import ru.vtb.core.data.static_data.dto.TransactionDates;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.Dates;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.testng.Assert.assertEquals;

/**
 * java.time вместо joda-time/SimpleDateFormat даёт тот же результат. Эталоны посчитаны СТАРЫМ кодом
 * (SimpleDateFormat + joda DateTime, зона JVM = зона случая) для фиксированных моментов до замены и записаны
 * константами. Случаи: Москва (полночь, конец года, 29 февраля, конец месяца) и Берлин (переход на летнее и
 * зимнее время — проверяет арифметику по шкале времени, в том числе BATM-283: -3 часа +10 секунд).
 */
public class DatesParityTest {

    private static final String[] NOW_PATTERNS = {"yyyy-MM-dd", "yyyyMMdd", "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "(z) yyyy-MM-dd'T'HH.mm.ss:SSS", "HHmmss", "yyyy"};

    /**
     * зона, момент, getCurrentDateInFormat(NOW_PATTERNS...), день года, BatmZod (+1 день), BatmAcc (+10 мин),
     * BATM-283 sending_message_zod (-1 день), BATM-283 time_start (-3 ч +10 с), "yyMM" через 1, 11, 98 месяцев
     */
    private static final String[][] NOW_CASES = {
            {"Europe/Moscow", "2026-12-02T10:15:30.123Z", "2026-12-02", "20261202", "2026-12-02T13:15:30.123", "2026-12-02T13:15:30.123Z", "(MSK) 2026-12-02T13.15.30:123", "131530", "2026", "336", "2026-12-03", "2026-12-02T13:25:30", "2026-12-01 13:15:30.123", "10:15:40", "2701", "2711", "3502"},
            {"Europe/Moscow", "2026-12-31T21:00:00.007Z", "2027-01-01", "20270101", "2027-01-01T00:00:00.007", "2027-01-01T00:00:00.007Z", "(MSK) 2027-01-01T00.00.00:007", "000000", "2027", "1", "2027-01-02", "2027-01-01T00:10:00", "2026-12-31 00:00:00.007", "21:00:10", "2702", "2712", "3503"},
            {"Europe/Moscow", "2028-02-29T01:59:59.999Z", "2028-02-29", "20280229", "2028-02-29T04:59:59.999", "2028-02-29T04:59:59.999Z", "(MSK) 2028-02-29T04.59.59:999", "045959", "2028", "60", "2028-03-01", "2028-02-29T05:09:59", "2028-02-28 04:59:59.999", "02:00:09", "2803", "2901", "3604"},
            {"Europe/Moscow", "2026-01-31T22:30:00Z", "2026-02-01", "20260201", "2026-02-01T01:30:00.000", "2026-02-01T01:30:00.000Z", "(MSK) 2026-02-01T01.30.00:000", "013000", "2026", "32", "2026-02-02", "2026-02-01T01:40:00", "2026-01-31 01:30:00.000", "22:30:10", "2603", "2701", "3404"},
            {"Europe/Berlin", "2027-03-28T00:30:00Z", "2027-03-28", "20270328", "2027-03-28T01:30:00.000", "2027-03-28T01:30:00.000Z", "(CET) 2027-03-28T01.30.00:000", "013000", "2027", "87", "2027-03-29", "2027-03-28T01:40:00", "2027-03-27 01:30:00.000", "22:30:10", "2704", "2802", "3505"},
            {"Europe/Berlin", "2027-03-28T01:30:00Z", "2027-03-28", "20270328", "2027-03-28T03:30:00.000", "2027-03-28T03:30:00.000Z", "(CEST) 2027-03-28T03.30.00:000", "033000", "2027", "87", "2027-03-29", "2027-03-28T03:40:00", "2027-03-27 03:30:00.000", "23:30:10", "2704", "2802", "3505"},
            {"Europe/Berlin", "2027-03-29T01:30:00Z", "2027-03-29", "20270329", "2027-03-29T03:30:00.000", "2027-03-29T03:30:00.000Z", "(CEST) 2027-03-29T03.30.00:000", "033000", "2027", "88", "2027-03-30", "2027-03-29T03:40:00", "2027-03-28 03:30:00.000", "00:30:10", "2704", "2802", "3505"},
            {"Europe/Berlin", "2027-10-31T00:30:00Z", "2027-10-31", "20271031", "2027-10-31T02:30:00.000", "2027-10-31T02:30:00.000Z", "(CEST) 2027-10-31T02.30.00:000", "023000", "2027", "304", "2027-11-01", "2027-10-31T02:40:00", "2027-10-30 02:30:00.000", "23:30:10", "2711", "2809", "3512"},
            {"Europe/Berlin", "2027-10-31T01:30:00Z", "2027-10-31", "20271031", "2027-10-31T02:30:00.000", "2027-10-31T02:30:00.000Z", "(CET) 2027-10-31T02.30.00:000", "023000", "2027", "304", "2027-11-01", "2027-10-31T02:40:00", "2027-10-30 02:30:00.000", "00:30:10", "2711", "2809", "3512"},
    };

    /** исходный шаблон, новый шаблон, значение, результат старого parseDateFromPatternToAnotherPattern */
    private static final String[][] PARSE_CASES = {
            {"yyyyMMddHHmmss", "yyyy-MM-dd'T'HH:mm:ss", "20241018143043", "2024-10-18T14:30:43"},
            {"yyyy-MM-dd", "yyyyMMdd", "2026-11-26", "20261126"},
            {"yyyy-MM-dd", "yyyy-MM-dd", "2028-02-29", "2028-02-29"},
            {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd", "2026-11-26 23:59:59", "2026-11-26"},
            {"yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd", "2026-11-26 23:59:59.999", "2026-11-26"},
            {"yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss", "2026-11-26 23:59:59.120", "2026-11-26 23:59:59"},
            {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss.S", "2026-11-26T08:05:09", "2026-11-26 08:05:09.0"},
            {"yyyyMMdd", "yyyy-MM-dd", "20261231", "2026-12-31"},
            {"dd/MM/yyyy", "yyyy-MM-dd", "05/01/2027", "2027-01-05"},
            {"HHmmss", "HH:mm:ss", "235959", "23:59:59"},
            {"ss.SSS", "ss.SSS", "59.123", "59.123"},
            {"yyyyMMddHHmmss", "yyyy-MM-dd", "20270328023000", "2027-03-28"},
    };

    @AfterMethod(alwaysRun = true)
    public void resetClock() {
        Dates.resetClock();
    }

    @DataProvider
    public Object[][] nowCases() {
        Object[][] rows = new Object[NOW_CASES.length][];
        for (int i = 0; i < NOW_CASES.length; i++) {
            rows[i] = new Object[]{NOW_CASES[i][0], NOW_CASES[i][1],
                    java.util.Arrays.copyOfRange(NOW_CASES[i], 2, NOW_CASES[i].length)};
        }
        return rows;
    }

    @DataProvider
    public Object[][] parseCases() {
        return PARSE_CASES;
    }

    private static ZonedDateTime fixNow(String zone, String instant) {
        Dates.setClock(Clock.fixed(Instant.parse(instant), ZoneId.of(zone)));
        return Dates.now();
    }

    @Test(groups = {"selftest"}, dataProvider = "nowCases",
            description = "Текущее время, день года и вычисления тестов (BatmZod, BatmAcc, BATM-283, срок карты) — как у SimpleDateFormat/joda")
    public void sameAsOldImplementation(String zone, String instant, String[] expected) {
        ZonedDateTime now = fixNow(zone, instant);
        for (int i = 0; i < NOW_PATTERNS.length; i++) {
            assertEquals(CommonHelper.getCurrentDateInFormat(NOW_PATTERNS[i]), expected[i], NOW_PATTERNS[i] + " @ " + zone + " " + instant);
        }
        int k = NOW_PATTERNS.length;
        assertEquals(String.valueOf(Dates.now().getDayOfYear()), expected[k++], "день года");
        assertEquals(BatmZodTests.bankDateAfterSwitch(now), expected[k++], "BatmZod: +1 день");
        assertEquals(BatmAccTests.reversalTransDate(now), expected[k++], "BatmAcc: +10 минут");
        assertEquals(BatmClearingSingleThreadTests.sendingMessageZodYesterday(now), expected[k++], "BATM-283: -1 день");
        assertEquals(BatmClearingSingleThreadTests.timeStartIn10Seconds(now), expected[k++], "BATM-283: -3 часа +10 секунд");
        for (int months : new int[]{1, 11, 98}) {
            assertEquals(TransactionDates.cardExpirationDate(now, months), expected[k++], "срок карты +" + months + " мес.");
        }
    }

    @Test(groups = {"selftest"}, dataProvider = "parseCases",
            description = "Разбор корректных дат всеми используемыми шаблонами — как у SimpleDateFormat")
    public void parseSameAsOldImplementation(String from, String to, String value, String expected) {
        fixNow("Europe/Moscow", "2026-12-02T10:15:30Z");
        assertEquals(CommonHelper.parseDateFromPatternToAnotherPattern(from, to, value), expected);
    }
}
