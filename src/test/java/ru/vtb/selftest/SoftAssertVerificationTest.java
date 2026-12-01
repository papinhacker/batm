package ru.vtb.selftest;

import org.testng.annotations.Test;
import ru.vtb.core.common.SoftAssertVerification;

import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

/**
 * Регрессия: softAssertEquals / softAssertNotEquals падали с NPE при actual == null.
 * Наследуемся от SoftAssertVerification, чтобы его @BeforeMethod/@AfterMethod отрабатывали как в боевых тестах.
 */
public class SoftAssertVerificationTest extends SoftAssertVerification {

    @Test(groups = {"selftest"}, description = "softAssertEquals(null, null) проходит без NPE")
    public void equalsBothNullPasses() {
        softAssertEquals(null, null, "оба null");
        softAssertAll();
    }

    @Test(groups = {"selftest"}, description = "softAssertEquals(null, значение) без NPE, проверка проваливается в softAssertAll")
    public void equalsNullActualFailsOnAssertAll() {
        softAssertEquals(null, true, "Поле 'sent_to_dp'");
        AssertionError e = expectThrows(AssertionError.class, this::softAssertAll);
        assertTrue(e.getMessage().contains("Поле 'sent_to_dp'"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "softAssertEquals(значение, null) проваливается в softAssertAll")
    public void equalsNullExpectedFailsOnAssertAll() {
        softAssertEquals("x", null, "expected null");
        expectThrows(AssertionError.class, this::softAssertAll);
    }

    @Test(groups = {"selftest"}, description = "softAssertEquals с равными значениями проходит")
    public void equalsEqualValuesPasses() {
        softAssertEquals(true, true, "boolean");
        softAssertEquals("SERVICE", "SERVICE", "string");
        softAssertAll();
    }

    @Test(groups = {"selftest"}, description = "softAssertNotEquals(null, значение) проходит без NPE")
    public void notEqualsNullActualPasses() {
        softAssertNotEquals(null, "x", "null и 'x' различаются");
        softAssertAll();
    }

    @Test(groups = {"selftest"}, description = "softAssertNotEquals(null, null) без NPE, проверка проваливается в softAssertAll")
    public void notEqualsBothNullFailsOnAssertAll() {
        softAssertNotEquals(null, null, "оба null");
        expectThrows(AssertionError.class, this::softAssertAll);
    }

    /** Модель для проверок рекурсивного сравнения */
    public static class Item {
        public String id;
        public String rrn;
        public java.math.BigDecimal amount;

        Item(String id, String rrn, String amount) {
            this.id = id;
            this.rrn = rrn;
            this.amount = new java.math.BigDecimal(amount);
        }
    }

    @Test(groups = {"selftest"}, description = "softCheck: recursive comparison игнорирует поле у элементов списка, без ручного setId(null)")
    public void softCheckRecursiveIgnoringFields() {
        var actual = java.util.List.of(new Item("generated-1", "111", "10.00"), new Item("generated-2", "222", "5"));
        var expected = java.util.List.of(new Item(null, "111", "10.00"), new Item(null, "222", "5"));
        softCheck("тела совпадают", () -> org.assertj.core.api.Assertions.assertThat(actual)
                .usingRecursiveComparison().ignoringFields("id").isEqualTo(expected));
        softAssertAll();
    }

    @Test(groups = {"selftest"}, description = "softCheck: провал копится до softAssertAll, текст содержит message и отличающееся поле")
    public void softCheckFailureIsCollected() {
        var actual = java.util.List.of(new Item("a", "111", "10.00"));
        var expected = java.util.List.of(new Item(null, "999", "10.00"));
        softCheck("Json ufx bodies are different", () -> org.assertj.core.api.Assertions.assertThat(actual)
                .usingRecursiveComparison().ignoringFields("id").isEqualTo(expected));
        AssertionError e = expectThrows(AssertionError.class, this::softAssertAll);
        assertTrue(e.getMessage().contains("Json ufx bodies are different"), e.getMessage());
        assertTrue(e.getMessage().contains("rrn"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "softCheck + JsonUnit: whenIgnoringPaths вместо обнуления полей перед toJson()")
    public void softCheckJsonUnitIgnoringPaths() {
        softCheck("сообщения совпадают", () -> net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson(
                        "{\"messageId\":\"m-1\",\"atmId\":\"A1\",\"accounts\":[{\"number\":\"1\"}]}")
                .whenIgnoringPaths("messageId")
                .isEqualTo("{\"atmId\":\"A1\",\"accounts\":[{\"number\":\"1\"}],\"messageId\":null}"));
        softAssertAll();
        softCheck("atmId отличается", () -> net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson("{\"atmId\":\"A1\"}")
                .isEqualTo("{\"atmId\":\"A2\"}"));
        AssertionError e = expectThrows(AssertionError.class, this::softAssertAll);
        assertTrue(e.getMessage().contains("atmId отличается"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Проверки разных потоков не смешиваются (parallel=methods на одном экземпляре)")
    public void threadsDoNotShareSoftAssertions() throws Exception {
        softAssertEquals(1, 1, "поток теста");
        Thread other = new Thread(() -> softAssertEquals(1, 2, "чужой поток"));
        other.start();
        other.join();
        softAssertAll(); // провал чужого потока сюда не попал
    }
}
