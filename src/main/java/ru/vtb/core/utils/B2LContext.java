package ru.vtb.core.utils;

import ru.vtb.b2l.Bin;
import ru.vtb.b2l.GenerationContext;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static ru.vtb.core.data.static_data.MapsKeysConstants.*;

/**
 * Данные стенда для генерации B2L-транзакций (библиотека b2llib):
 * <ul>
 *     <li>дата транзакции — опердень сервиса trans-agr-srv, читается при каждой генерации;</li>
 *     <li>терминалы — из БД клиринга, каждый список читается один раз за прогон при первом обращении;</li>
 *     <li>часы — {@link Dates#clock()}; карта — внутренних платёжных систем ВТБ; мерчант — "Open Bank", город —
 *     случайный (Datafaker).</li>
 * </ul>
 */
public final class B2LContext {

    private static final Map<String, List<String>> TERMINALS = new ConcurrentHashMap<>();

    private B2LContext() {
    }

    /**
     * @return контекст генерации (часы — текущие {@link Dates#clock()})
     */
    public static GenerationContext get() {
        return new GenerationContext(
                Dates.clock(),
                () -> LocalDate.parse(CommonHelper.parseDateFromPatternToAnotherPattern("yyyy-MM-dd", "yyyyMMdd",
                        DBHelper.TransAgrSrv.getCurrentBankDate()), DateTimeFormatter.BASIC_ISO_DATE),
                Bin::genRandAccNumWithOnlyVtbBin,
                () -> CommonHelper.usFaker.address().cityName(),
                "Open Bank",
                () -> CommonHelper.getRandomFromList(flToJsonTerminals(true)),
                B2LContext::terminalsByType);
    }

    /**
     * @return терминалы ФЛ, конвертируемых в JSON, с признаком миграции migrated
     */
    public static List<String> flToJsonTerminals(boolean migrated) {
        return TERMINALS.computeIfAbsent("fl:" + migrated,
                key -> List.copyOf(DBHelper.Clearing.getFlToJsonDevicesIds(migrated)));
    }

    /**
     * @return терминалы ЮЛ, конвертируемых в JSON, с признаком миграции migrated
     */
    public static List<String> corpToJsonTerminals(boolean migrated) {
        return TERMINALS.computeIfAbsent("corp:" + migrated,
                key -> List.copyOf(DBHelper.Clearing.getCorpToJsonDevicesIds(migrated)));
    }

    private static List<String> terminalsByType(String terminalType) {
        Supplier<List<String>> terminals = switch (terminalType) {
            case CORP_TO_JSON_M_T -> () -> corpToJsonTerminals(true);
            case FL_TO_JSON_M_T -> () -> flToJsonTerminals(true);
            case FL_TO_JSON_M_F -> () -> flToJsonTerminals(false);
            default -> null;
        };
        return terminals == null ? null : terminals.get();
    }
}
