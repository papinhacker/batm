package ru.vtb.selftest;

import ru.vtb.core.utils.Dates;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;
import ru.vtb.core.data.static_data.B2LMask;
import ru.vtb.core.utils.B2LHelper;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.testng.Assert.*;

/**
 * Характеризационные тесты: фиксируют ТЕКУЩЕЕ поведение B2LHelper.generateBase2LikeFileName / substringFileMask.
 */
public class B2LHelperCharacterizationTest {

    /**
     * Имена в прогоне не повторяются (B2LFileNameRegistry, 10 на маску в день), поэтому итераций меньше, чем имён:
     * на 1 декабря пул маски — 3350 имён.
     */
    private static final int ITERATIONS = 200;

    @BeforeMethod
    public void resetIssuedNames() {
        B2LHelper.issuedFileNames().reset();
    }

    @AfterMethod(alwaysRun = true)
    public void resetJodaClock() {
        Dates.resetClock();
        B2LHelper.issuedFileNames().reset();
    }

    @DataProvider
    public Object[][] masks() {
        B2LMask[] values = B2LMask.values();
        Object[][] data = new Object[values.length][];
        for (int i = 0; i < values.length; i++) {
            data[i] = new Object[]{values[i]};
        }
        return data;
    }

    @Test(groups = {"selftest"}, dataProvider = "masks",
            description = "Имя файла = маска + префикс 01-05 или 21-25 + '.' + трёхзначный день года")
    public void generatedNameHasMaskPrefixAndDayOfYear(B2LMask mask) {
        // фиксированная дата: на реальной дате в начале года пул имён (10 x день года) меньше числа итераций
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 12, 1, 12, 0)));
        Pattern pattern = Pattern.compile(Pattern.quote(mask.getName()) + "(\\d{2})\\.(\\d{3})");
        int todayDayOfYear = Dates.now().getDayOfYear();
        Set<String> prefixes = new HashSet<>();
        for (int i = 0; i < ITERATIONS; i++) {
            String name = B2LHelper.generateBase2LikeFileName(mask);
            Matcher m = pattern.matcher(name);
            assertTrue(m.matches(), "Неожиданный формат имени файла: " + name);
            String prefix = m.group(1);
            assertTrue(prefix.matches("0[1-5]|2[1-5]"), "Префикс должен быть 01-05 или 21-25: " + name);
            assertNotEquals(prefix, "06", "Префикс 06 не генерируется: " + name);
            assertNotEquals(prefix, "26", "Префикс 26 не генерируется: " + name);
            int day = Integer.parseInt(m.group(2));
            // День года — в пределах текущего года, сегодняшний день включительно.
            assertTrue(day >= 1 && day <= todayDayOfYear,
                    "День года %d должен быть в [1, %d]: %s".formatted(day, todayDayOfYear, name));
            prefixes.add(prefix);
        }
        // Обе группы префиксов реально выпадают (выбор группы 50/50, внутри группы равномерно).
        assertTrue(prefixes.stream().anyMatch(p -> p.startsWith("0")), "Не выпал ни один префикс 01-05: " + prefixes);
        assertTrue(prefixes.stream().anyMatch(p -> p.startsWith("2")), "Не выпал ни один префикс 21-25: " + prefixes);
        assertEquals(prefixes, Set.of("01", "02", "03", "04", "05", "21", "22", "23", "24", "25"),
                "За %d итераций должны выпасть все 10 префиксов".formatted(ITERATIONS));
    }

    @Test(groups = {"selftest"}, description = "2 января возможны дни 001 и 002, оба выпадают")
    public void secondOfJanuaryGivesDay001Or002() {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 1, 2, 12, 0)));
        Set<String> days = new HashSet<>();
        for (int i = 0; i < 20; i++) { // 2 дня x 10 имён
            String name = B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto);
            days.add(name.substring(name.length() - 3));
        }
        assertEquals(days, Set.of("001", "002"));
    }

    // Регрессия: раньше 1 января падало IllegalArgumentException (nextInt(1, 1)).
    @Test(groups = {"selftest"}, description = "1 января день всегда 001")
    public void firstOfJanuaryGivesDay001() {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 1, 1, 12, 0)));
        for (int i = 0; i < 10; i++) { // 10 имён на день; 11-е — ошибка (B2LFileNameRegistryTest)
            assertTrue(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto).endsWith(".001"));
        }
    }

    @Test(groups = {"selftest"}, description = "31 декабря високосного года возможен день 366")
    public void lastDayOfLeapYearReaches366() {
        Dates.setClock(fixedAt(LocalDateTime.of(2028, 12, 31, 12, 0)));
        boolean seen366 = false;
        for (int i = 0; i < 5000 && !seen366; i++) {
            String name = B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto);
            String day = name.substring(name.length() - 3);
            assertTrue(Integer.parseInt(day) >= 1 && Integer.parseInt(day) <= 366, day);
            seen366 = day.equals("366");
        }
        assertTrue(seen366, "За 5000 итераций должен выпасть день 366");
    }

    @Test(groups = {"selftest"}, description = "С postfix к маске дописывается ровно postfix, без '.ДДД'")
    public void postfixReplacesWholeSuffix() {
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "01.330"), "D_038cto01.330");
        // Из-за приоритета тернарного оператора '.ДДД' дописывается только к случайному префиксу.
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask._298cto, "03"), "298cto03");
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.CORP_038cto, ""), "CORP_038cto");
        // Используется только первый postfix, остальные игнорируются.
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask._038cts, "21.100", "22.200"), "038cts21.100");
    }

    // KNOWN-BUG: postfix не проверяется — через него можно получить префикс 06/26 (и любой мусор),
    // хотя случайная генерация такие префиксы не выдаёт.
    @Test(groups = {"selftest"}, description = "postfix не валидируется (KNOWN-BUG)")
    public void postfixIsNotValidated() {
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "06.001"), "D_038cto06.001");
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "26.999"), "D_038cto26.999");
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "xx"), "D_038ctoxx");
    }

    @Test(groups = {"selftest"}, dataProvider = "masks",
            description = "substringFileMask отрезает сгенерированный суффикс, recognize возвращает исходную маску")
    public void substringFileMaskRoundTrip(B2LMask mask) {
        for (int i = 0; i < 200; i++) {
            String name = B2LHelper.generateBase2LikeFileName(mask);
            assertEquals(B2LHelper.substringFileMask(name), mask.getName(), "Имя: " + name);
            assertEquals(B2LMask.recognize(name), mask, "Имя: " + name);
        }
    }

    @Test(groups = {"selftest"}, description = "substringFileMask удаляет только хвост вида 'ДД.ДДД' в конце строки")
    public void substringFileMaskExamples() {
        assertEquals(B2LHelper.substringFileMask("D_038cto05.123"), "D_038cto");
        assertEquals(B2LHelper.substringFileMask("CORP_038ctd21.001"), "CORP_038ctd");
        assertEquals(B2LHelper.substringFileMask("298cto25.366"), "298cto");
        // Префикс не проверяется: 06/26/99 отрезаются так же.
        assertEquals(B2LHelper.substringFileMask("D_038cto06.001"), "D_038cto");
        assertEquals(B2LHelper.substringFileMask("D_038cto26.001"), "D_038cto");
        assertEquals(B2LHelper.substringFileMask("D_038cto99.999"), "D_038cto");
        // Без суффикса и с суффиксом не того формата строка не меняется.
        assertEquals(B2LHelper.substringFileMask("D_038cto"), "D_038cto");
        assertEquals(B2LHelper.substringFileMask("D_038cto5.123"), "D_038cto5.123");
        assertEquals(B2LHelper.substringFileMask("D_038cto05.12"), "D_038cto05.12");
        assertEquals(B2LHelper.substringFileMask("D_038cto05.123.xml"), "D_038cto05.123.xml");
        // Отрезаются только последние 6 символов: лишние цифры перед ними остаются частью маски.
        assertEquals(B2LHelper.substringFileMask("D_038cto105.123"), "D_038cto1");
        assertEquals(B2LHelper.substringFileMask("05.123"), "");
    }

    @Test(groups = {"selftest"}, description = "recognize падает на имени без известной маски")
    public void recognizeUnknownMaskThrows() {
        RuntimeException e = expectThrows(RuntimeException.class, () -> B2LMask.recognize("base2like"));
        assertEquals(e.getMessage(), "Unable to recognize file mask of file - base2like");
    }

    /** Фиксированные часы: местное время в зоне JVM по умолчанию (как раньше joda DateTimeUtils.setCurrentMillisFixed) */
    private static Clock fixedAt(LocalDateTime local) {
        ZoneId zone = ZoneId.systemDefault();
        return Clock.fixed(local.atZone(zone).toInstant(), zone);
    }
}
