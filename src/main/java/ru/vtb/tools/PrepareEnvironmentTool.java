package ru.vtb.tools;

import ru.vtb.core.common.Log;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.sql.DataSources;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Подготовка стенда перед прогоном (бывший PrepareTestEnvironment + PrepareEnvironment.xml): не тест, а утилита.
 * <pre>
 * java -Dcenv=test -Dekey=&lt;ключ&gt; -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.PrepareEnvironmentTool \
 *      updateOperday updateZodStartTime truncateTransactionsInRouteS3
 * </pre>
 * Действия (одно или несколько, выполняются по порядку):
 * <ul>
 *     <li>{@code updateOperday} — опердень batm_transactions_agr = текущая дата;</li>
 *     <li>{@code updateZodStartTime} — zod_management.time_start = '23:30:00' (batm_clearing);</li>
 *     <li>{@code truncateTransactionsInRouteS3} — truncate таблицы transactions (batm_acc_route_s3).</li>
 * </ul>
 * Ошибка любого действия — исключение (код возврата JVM 1), следующие действия не выполняются.
 */
public final class PrepareEnvironmentTool {

    private static final Map<String, Runnable> ACTIONS = new LinkedHashMap<>();

    static {
        ACTIONS.put("updateOperday",
                () -> DBHelper.TransAgr.setCurrentBankDate(CommonHelper.getCurrentDateInFormat("yyyy-MM-dd")));
        ACTIONS.put("updateZodStartTime", () -> DBHelper.Clearing.updateTimeStartInManagementZod("23:30:00"));
        ACTIONS.put("truncateTransactionsInRouteS3", DBHelper.BatmAccRouteS3::truncateTransactions);
    }

    private PrepareEnvironmentTool() {
    }

    public static void main(String... actions) {
        List<Runnable> toRun = resolve(actions);
        try {
            for (int i = 0; i < toRun.size(); i++) {
                Log.info("Подготовка окружения: " + actions[i]);
                toRun.get(i).run();
            }
        } finally {
            DataSources.closeAll();
        }
    }

    /**
     * @return действия по именам; неизвестное имя или пустой список — IllegalArgumentException (до обращения к БД)
     */
    static List<Runnable> resolve(String... actions) {
        if (actions == null || actions.length == 0) {
            throw new IllegalArgumentException("Не заданы действия. Допустимые: " + actionNames());
        }
        return Arrays.stream(actions).map(name -> {
            Runnable action = ACTIONS.get(name);
            if (action == null) {
                throw new IllegalArgumentException("Неизвестное действие '%s'. Допустимые: %s".formatted(name, actionNames()));
            }
            return action;
        }).toList();
    }

    public static List<String> actionNames() {
        return List.copyOf(ACTIONS.keySet());
    }
}
