package ru.vtb.selftest.retry;

import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;
import org.testng.internal.annotations.TestAnnotation;
import ru.vtb.core.common.Groups;
import ru.vtb.core.common.RetryAnalyzer;
import ru.vtb.core.common.test_runners.RunLifecycle;
import ru.vtb.core.common.listeners.TestNGListener;
import ru.vtb.selftest.retry.fixtures.FlakyFixture;
import ru.vtb.selftest.retry.fixtures.RetryCounters;

import static org.testng.Assert.*;

/**
 * Тесты serial (меняют общее состояние стенда) не повторяются RetryAnalyzer'ом.
 */
public class SerialRetryTest {

    @AfterMethod(alwaysRun = true)
    public void cleanUp() {
        System.clearProperty("retryOnFailCount");
        RetryCounters.clear();
    }

    @Test(groups = {"selftest"}, description = "transform: serial — без RetryAnalyzer, остальные — с ним")
    public void transformSkipsSerial() {
        TestAnnotation serial = new TestAnnotation();
        serial.setGroups(new String[]{Groups.BATM_ZOD, Groups.SERIAL});
        new TestNGListener().transform(serial, null, null, null);
        assertNotEquals(serial.getRetryAnalyzerClass(), RetryAnalyzer.class);

        TestAnnotation ordinary = new TestAnnotation();
        ordinary.setGroups(new String[]{Groups.BATM_ACC});
        new TestNGListener().transform(ordinary, null, null, null);
        assertEquals(ordinary.getRetryAnalyzerClass(), RetryAnalyzer.class);
        assertTrue(RetryAnalyzer.isSerial(new String[]{"x", Groups.SERIAL}));
        assertFalse(RetryAnalyzer.isSerial(null));
    }

    private static TestNG nestedRun(boolean addListenerExplicitly) {
        System.setProperty("retryOnFailCount", "1");
        RetryCounters.clear();
        TestNG testNG = new TestNG();
        testNG.setOutputDirectory("target/selftest-nested-retry");
        testNG.setTestClasses(new Class[]{FlakyFixture.class});
        if (addListenerExplicitly) {
            testNG.addListener(new TestNGListener());
        }
        // управляемый запуск (как TestsRunner): TestNGListener не стартует Kafka
        RunLifecycle.run(testNG, new RunLifecycle.Hooks() {
            @Override
            public void begin() {
            }

            @Override
            public void end() {
            }
        });
        return testNG;
    }

    @Test(groups = {"selftest"}, description = "TestNGListener подключён явно: обычный тест повторяется, serial — нет")
    public void serialIsNotRetried() {
        TestNG testNG = nestedRun(true);
        assertEquals(RetryCounters.calls("ordinary"), 2, "обычный тест повторён после падения");
        assertEquals(RetryCounters.calls("serial"), 1, "serial-тест не повторяется");
        assertNotEquals(testNG.getStatus(), 0, "падение serial-теста остаётся падением");
    }

    /**
     * KNOWN-ISSUE (до этой задачи): TestNG не применяет IAnnotationTransformer, объявленный через @Listeners,
     * а TestNGListener подключён только так (BaseAPIState) — RetryAnalyzer фактически не назначается и
     * -DretryOnFailCount не действует ни на какие тесты. Тест фиксирует это поведение.
     */
    @Test(groups = {"selftest"}, description = "Только @Listeners (как в BaseAPIState): RetryAnalyzer не назначается — повторов нет")
    public void retryIsNotWiredViaListenersAnnotation() {
        nestedRun(false);
        assertEquals(RetryCounters.calls("ordinary"), 1);
        assertEquals(RetryCounters.calls("serial"), 1);
    }
}
