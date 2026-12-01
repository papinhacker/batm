package ru.vtb.selftest;

import org.testng.annotations.Test;
import ru.vtb.api.common.utils.DbRowComparison;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testng.Assert.assertThrows;

/**
 * Сравнение строк clearing_data по значениям (вместо List&lt;Map&gt;.toString()).
 */
public class DbRowComparisonTest {

    private static final Set<String> AMOUNTS = Set.of("amount", "amount_fee");

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            row.put((String) kv[i], kv[i + 1]);
        }
        return row;
    }

    private static void assertSame(List<Map<String, Object>> fromDb, List<Map<String, Object>> expected) {
        Set<String> columns = expected.get(0).keySet();
        assertThat(DbRowComparison.normalize(fromDb, columns, AMOUNTS)).usingRecursiveComparison()
                .withComparatorForType(DbRowComparison.AMOUNT_COMPARATOR, BigDecimal.class)
                .isEqualTo(DbRowComparison.normalize(expected, columns, AMOUNTS));
    }

    @Test(groups = {"selftest"}, description = "Суммы — как числа (100.5 = 100.50, '1.00' = 1), колонки только из БД не мешают")
    public void equalValues() {
        var fromDb = List.of(row("rrn", "111", "sic", "6011", "amount", new BigDecimal("100.50"), "amount_fee", new BigDecimal("1"),
                "trans_date", java.sql.Timestamp.valueOf("2024-01-02 03:04:05.0")));
        var expected = List.of(row("rrn", "111", "amount", 100.5, "amount_fee", "1.00", "trans_date", "2024-01-02 03:04:05.0"));
        assertSame(fromDb, expected);
    }

    @Test(groups = {"selftest"}, description = "Другое значение или другое число строк — провал")
    public void differentValuesFail() {
        var expected = List.of(row("rrn", "111", "amount", 100.5, "amount_fee", "1.00"));
        assertThrows(AssertionError.class, () -> assertSame(
                List.of(row("rrn", "111", "amount", new BigDecimal("100.51"), "amount_fee", new BigDecimal("1"))), expected));
        assertThrows(AssertionError.class, () -> assertSame(
                List.of(row("rrn", "112", "amount", new BigDecimal("100.5"), "amount_fee", new BigDecimal("1"))), expected));
        assertThrows(AssertionError.class, () -> assertSame(List.of(), expected));
        assertThrows(AssertionError.class, () -> assertSame(
                List.of(row("rrn", "111", "amount", null, "amount_fee", new BigDecimal("1"))), expected));
    }
}
