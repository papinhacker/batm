package ru.vtb.selftest;

import ru.vtb.core.utils.Dates;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.data.static_data.B2LMask;
import ru.vtb.core.utils.B2LHelper;

import java.util.*;
import java.util.concurrent.*;

import static org.testng.Assert.*;

/**
 * Имена B2L-файлов в прогоне не повторяются: сервис игнорирует файл с уже загружавшимся именем.
 */
public class B2LFileNameRegistryTest {

    @BeforeMethod
    public void resetRegistry() {
        B2LHelper.issuedFileNames().reset();
    }

    @AfterMethod(alwaysRun = true)
    public void resetClock() {
        Dates.resetClock();
        B2LHelper.issuedFileNames().reset();
    }

    @Test(groups = {"selftest"}, description = "1 января: 10 разных имён подряд, 11-е — ошибка 'использованы все 10 имён'")
    public void tenNamesThenError() {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 1, 1, 12, 0)));
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            assertTrue(names.add(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto)), "повтор имени: " + names);
        }
        Set<String> expected = new HashSet<>();
        for (String prefix : List.of("01", "02", "03", "04", "05", "21", "22", "23", "24", "25")) {
            expected.add("D_038cto" + prefix + ".001");
        }
        assertEquals(names, expected, "выданы ровно 10 имён дня 001, без 06/26");
        IllegalStateException e = expectThrows(IllegalStateException.class,
                () -> B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto));
        assertEquals(e.getMessage(), "для маски D_038cto на день 001 использованы все 10 имён");
        // другая маска независима
        assertTrue(B2LHelper.generateBase2LikeFileName(B2LMask._298cto).endsWith(".001"));
    }

    @Test(groups = {"selftest"}, description = "Исчерпанный день — берётся другой день со свободными именами (2 января: 20 имён)")
    public void exhaustedDayFallsBackToAnotherDay() {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 1, 2, 12, 0)));
        Set<String> names = new HashSet<>();
        Set<String> days = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            String name = B2LHelper.generateBase2LikeFileName(B2LMask.OPS_038ctd);
            assertTrue(names.add(name), "повтор имени: " + name);
            days.add(name.substring(name.length() - 3));
        }
        assertEquals(days, Set.of("001", "002"));
        IllegalStateException e = expectThrows(IllegalStateException.class,
                () -> B2LHelper.generateBase2LikeFileName(B2LMask.OPS_038ctd));
        assertTrue(e.getMessage().matches("для маски OPS_038ctd на день 00[12] использованы все 10 имён"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Параллельные вызовы (8 потоков x 100) не дают дублей; префиксы 06/26 не выдаются")
    public void parallelCallsGiveNoDuplicates() throws Exception {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 12, 1, 12, 0)));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<List<String>>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    List<String> names = new ArrayList<>();
                    for (int i = 0; i < 100; i++) {
                        names.add(B2LHelper.generateBase2LikeFileName(B2LMask.CORP_038cto));
                    }
                    return names;
                }));
            }
            List<String> all = new ArrayList<>();
            for (Future<List<String>> future : futures) {
                all.addAll(future.get(60, TimeUnit.SECONDS));
            }
            assertEquals(new HashSet<>(all).size(), 800, "дубли среди 800 имён");
            for (String name : all) {
                assertTrue(name.matches("CORP_038cto(0[1-5]|2[1-5])\\.\\d{3}"), name);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test(groups = {"selftest"}, description = "Явный postfix регистрируется: генератор его не выдаёт, повтор явного имени — ошибка")
    public void explicitPostfixIsRegistered() {
        Dates.setClock(fixedAt(LocalDateTime.of(2027, 1, 1, 12, 0)));
        assertEquals(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "01.001"), "D_038cto01.001");
        Set<String> generated = new HashSet<>();
        for (int i = 0; i < 9; i++) {
            generated.add(B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto));
        }
        assertFalse(generated.contains("D_038cto01.001"));
        assertEquals(generated.size(), 9);
        expectThrows(IllegalStateException.class, () -> B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto));
        IllegalStateException repeat = expectThrows(IllegalStateException.class,
                () -> B2LHelper.generateBase2LikeFileName(B2LMask.D_038cto, "01.001"));
        assertTrue(repeat.getMessage().startsWith("имя B2L-файла 'D_038cto01.001' уже выдано в этом прогоне"), repeat.getMessage());
    }

    /** Фиксированные часы: местное время в зоне JVM по умолчанию (как раньше joda DateTimeUtils.setCurrentMillisFixed) */
    private static Clock fixedAt(LocalDateTime local) {
        ZoneId zone = ZoneId.systemDefault();
        return Clock.fixed(local.atZone(zone).toInstant(), zone);
    }
}
