package ru.vtb.core.common;

import java.util.List;

/**
 * Группы TestNG для {@code @Test(groups = ...)}.
 * <p>
 * Сервисная группа — значение атрибута {@code name} сьюта TestXML, в котором тест запускается (имя сервиса);
 * тест из сьютов разных сервисов получает несколько групп. Тесты из сьютов с {@code parallel="none"} —
 * дополнительно {@link #SERIAL}. Офлайн-проверка: ru.vtb.selftest.TestAnnotationsTest.
 */
public final class Groups {

    public static final String BATM_ACC = "batm-acc";
    public static final String BATM_ACC_ROUTE_S3 = "batm-acc-route-s3";
    public static final String BATM_BIN = "batm-bin";
    public static final String BATM_CLEARING = "batm-clearing";
    public static final String BATM_INTEGR_SIOR = "batm-integr-sior";
    public static final String BATM_DP = "batm-dp";
    public static final String BATM_OPERATIONS_SIOR = "batm-operations-sior";
    public static final String BATM_TRANSACTIONS_AGR = "batm-transactions-agr";
    public static final String SOLAR_E2E_SUITE = "solar-e2e-suite";
    /** Тесты BatmZodTests: в сьютах TestXML их нет */
    public static final String BATM_ZOD = "batm-zod";

    /** Однопоточные тесты (сьюты с parallel="none") — в дополнение к сервисной группе */
    public static final String SERIAL = "serial";

    /** Все сервисные группы (без {@link #SERIAL}) */
    public static final List<String> SERVICES = List.of(BATM_ACC, BATM_ACC_ROUTE_S3, BATM_BIN, BATM_CLEARING,
            BATM_INTEGR_SIOR, BATM_DP, BATM_OPERATIONS_SIOR, BATM_TRANSACTIONS_AGR, SOLAR_E2E_SUITE, BATM_ZOD);

    private Groups() {
    }
}
