package ru.vtb.core.db;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Условие поиска для {@link BaseRepository}: HQL-условие по атрибутам entity (часть после {@code where}),
 * именованные параметры и описание — для логов, вложений Allure и текста ошибок.
 * <pre>
 * Where.of("instructionId = :id and status = :status", "id", instructionId, "status", "NEW")
 * </pre>
 * Имена атрибутов проверяет Hibernate: опечатка — ошибка с именем атрибута, а не пустой результат.
 */
public record Where(String hql, Map<String, Object> params, String description) {

    public Where {
        Objects.requireNonNull(hql, "hql");
        params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
        Objects.requireNonNull(description, "description");
    }

    /**
     * @param nameValuePairs имя параметра, значение, имя, значение…
     */
    public static Where of(String hql, Object... nameValuePairs) {
        if (nameValuePairs.length % 2 != 0) {
            throw new IllegalArgumentException("Параметры условия '%s' — пары имя/значение, передано %d значений"
                    .formatted(hql, nameValuePairs.length));
        }
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < nameValuePairs.length; i += 2) {
            if (!(nameValuePairs[i] instanceof String name)) {
                throw new IllegalArgumentException("Имя параметра условия '%s' должно быть строкой: %s".formatted(hql, nameValuePairs[i]));
            }
            if (nameValuePairs[i + 1] == null) {
                throw new IllegalArgumentException("Параметр '%s' условия '%s' — null (для null пишите 'is null' в условии)"
                        .formatted(name, hql));
            }
            params.put(name, nameValuePairs[i + 1]);
        }
        return new Where(hql, params, params.isEmpty() ? hql : hql + " " + params);
    }

    /**
     * @return то же условие со своим описанием
     */
    public Where describedAs(String newDescription) {
        return new Where(hql, params, newDescription);
    }

    @Override
    public String toString() {
        return description;
    }
}
