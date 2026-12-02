package ru.vtb.core.common;

import org.assertj.core.api.SoftAssertions;
import org.assertj.core.api.SoftAssertionsProvider;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;

import java.util.Objects;

/**
 * Мягкие проверки теста: копятся до {@link #softAssertAll()}, провал каждой сразу пишется в лог.
 * <p>
 * Реализация — AssertJ {@link SoftAssertions}, своя на каждый поток: при parallel=methods методы одного класса
 * выполняются на одном экземпляре в разных потоках, и проверки одного теста не смешиваются с другим.
 * Произвольные проверки AssertJ/JsonUnit (рекурсивное сравнение, JSON) — через {@link #softCheck}.
 */
public class SoftAssertVerification {

    private static final ThreadLocal<SoftAssertions> SOFTLY = new ThreadLocal<>();

    @BeforeMethod(alwaysRun = true)
    public void softAssertVerificationBeforeMethod() {
        SOFTLY.set(new SoftAssertions());
    }

    @AfterMethod(alwaysRun = true)
    public void softAssertVerificationAfterMethod() {
        SOFTLY.remove();
    }

    /**
     * @return мягкие проверки текущего потока (теста)
     */
    protected SoftAssertions softly() {
        SoftAssertions softly = SOFTLY.get();
        if (softly == null) {
            softly = new SoftAssertions();
            SOFTLY.set(softly);
        }
        return softly;
    }

    public void softAssertTrue(boolean condition, String message) {
        softly().assertThat(condition).as(message).isTrue();
        if (!condition) {
            Log.assertFail(message);
        }
    }

    public void softAssertFalse(boolean condition, String message) {
        softly().assertThat(condition).as(message).isFalse();
        if (condition) {
            Log.assertFail(message);
        }
    }

    public void softAssertNull(Object object, String message) {
        softly().assertThat(object).as(message).isNull();
        if (object != null) {
            Log.assertFail(message);
        }
    }

    public void softAssertNotNull(Object object, String message) {
        softly().assertThat(object).as(message).isNotNull();
        if (Objects.isNull(object)) {
            Log.assertFail(message);
        }
    }

    public void softAssertEquals(Object actual, Object expected, String message) {
        softly().assertThat(actual).as(message).isEqualTo(expected);
        if (!Objects.deepEquals(actual, expected)) {
            Log.assertFail("%s.%nDifference:%nActual   : '%s'%nExpected : '%s'".formatted(message, actual, expected));
        }
    }

    public void softAssertNotEquals(Object actual, Object expected, String message) {
        softly().assertThat(actual).as(message).isNotEqualTo(expected);
        if (Objects.deepEquals(actual, expected)) {
            Log.assertFail("%s.%nObjects must be not equals:%nActual   : '%s'%nExpected : '%s'".formatted(message, actual, expected));
        }
    }

    /**
     * Произвольная проверка AssertJ/JsonUnit как мягкая, например:
     * <pre>
     * softCheck("Неверное сообщение", () -&gt; assertThat(actual).usingRecursiveComparison()
     *         .ignoringFields("messageId").isEqualTo(expected));
     * </pre>
     * Провал копится до {@link #softAssertAll()} с текстом message и сразу пишется в лог.
     */
    public void softCheck(String message, SoftAssertionsProvider.ThrowingRunnable assertion) {
        int before = softly().errorsCollected().size();
        softly().check(() -> {
            try {
                assertion.run();
            } catch (AssertionError e) {
                throw new AssertionError(message + ": " + e.getMessage(), e);
            }
        });
        if (softly().errorsCollected().size() > before) {
            Log.assertFail("%s.%n%s".formatted(message, softly().errorsCollected().get(softly().errorsCollected().size() - 1).getMessage()));
        }
    }

    public void softAssertAll() {
        softly().assertAll();
    }
}
