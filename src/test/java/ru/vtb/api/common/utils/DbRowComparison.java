package ru.vtb.api.common.utils;

import java.math.BigDecimal;
import java.util.*;

/**
 * Сравнение строк БД (DBHelper: Map колонка → значение) с ожидаемыми по значениям, а не по toString().
 * Сравниваются только колонки, которые есть в ожидаемых строках; суммы — как числа (BigDecimal, без учёта
 * масштаба: 100.5 = 100.50), прочее — как строки ({@code String.valueOf}, как раньше в toString).
 */
public final class DbRowComparison {

    private DbRowComparison() {
    }

    /** Сравнение сумм по значению (без учёта масштаба); null — меньше любого числа, равен только null */
    public static final Comparator<BigDecimal> AMOUNT_COMPARATOR = Comparator.nullsFirst(BigDecimal::compareTo);

    /**
     * @param rows          строки (из БД или ожидаемые)
     * @param columns       сравниваемые колонки (ключи ожидаемых строк)
     * @param numberColumns колонки-суммы: значение → BigDecimal
     * @return строки только с этими колонками, в том же порядке; значения нормализованы для сравнения
     */
    public static List<Map<String, Object>> normalize(List<Map<String, Object>> rows, Collection<String> columns,
                                                      Set<String> numberColumns) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            for (String column : columns) {
                Object value = row.get(column);
                normalized.put(column, value == null ? null
                        : numberColumns.contains(column) ? new BigDecimal(String.valueOf(value)) : String.valueOf(value));
            }
            result.add(normalized);
        }
        return result;
    }
}
