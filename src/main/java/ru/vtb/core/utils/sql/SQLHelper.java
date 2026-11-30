package ru.vtb.core.utils.sql;

import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import ru.vtb.core.common.Log;
import ru.vtb.core.utils.sql.results.ResultSetComposer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.awaitility.pollinterval.FibonacciPollInterval.fibonacci;

/**
 * Запросы к одной БД стенда через пул соединений ({@link DataSources}).
 * <ul>
 *     <li>ошибка SQL — RuntimeException с именем БД, текстом запроса и параметрами; пустой результат — не ошибка;</li>
 *     <li>{@code await*} опрашивают БД, пока не появятся строки; таймаут — пустой результат и warning в лог,
 *     а ошибка SQL во время опроса — сразу исключение;</li>
 *     <li>параметры запроса передаются только varargs {@code params} (таймаут — отдельным Duration).</li>
 * </ul>
 */
public class SQLHelper {

    private final String dbName;
    private final Supplier<DataSource> dataSource;

    public SQLHelper(Database database) {
        this(database.getDbName(), () -> DataSources.get(database));
    }

    /**
     * Для офлайн-тестов: своя БД (например, H2) вместо стенда.
     */
    public SQLHelper(String dbName, DataSource dataSource) {
        this(dbName, () -> dataSource);
    }

    private SQLHelper(String dbName, Supplier<DataSource> dataSource) {
        this.dbName = dbName;
        this.dataSource = dataSource;
    }

    /**
     * Выполняет запрос на изменение данных.
     */
    public void executeUpdate(String sqlQuery, Object... params) {
        logQuery(sqlQuery, params, true);
        try (Connection connection = dataSource.get().getConnection();
             PreparedStatement statement = prepare(connection, sqlQuery, params)) {
            statement.executeUpdate();
        } catch (SQLException e) {
            throw sqlError(e, sqlQuery, params);
        }
    }

    /**
     * @return строки результата (колонка → значение); пустой список, если строк нет
     */
    public List<Map<String, Object>> query(String sqlQuery, Object... params) {
        logQuery(sqlQuery, params, true);
        return execute(ResultSetComposer.ROWS_COMPOSER, sqlQuery, params);
    }

    /**
     * То же, что {@link #query}, но текст запроса пишется в лог только на уровне DEBUG (для частых опросов).
     */
    public List<Map<String, Object>> queryQuiet(String sqlQuery, Object... params) {
        logQuery(sqlQuery, params, false);
        return execute(ResultSetComposer.ROWS_COMPOSER, sqlQuery, params);
    }

    /**
     * Опрашивает БД, пока запрос не вернёт строки.
     *
     * @return строки результата; по таймауту — пустой список и warning в лог
     */
    public List<Map<String, Object>> awaitRows(String sqlQuery, Duration timeout, Object... params) {
        logQuery(sqlQuery, params, true);
        if (timeout.isZero() || timeout.isNegative()) {
            // как раньше: таймаут 0 — один запрос без ожидания
            return execute(ResultSetComposer.ROWS_COMPOSER, sqlQuery, params);
        }
        List<List<Map<String, Object>>> last = new ArrayList<>(List.of(List.of()));
        List<RuntimeException> failure = new ArrayList<>();
        try {
            Awaitility.await()
                    .pollInSameThread()
                    .atMost(timeout)
                    .pollDelay(Duration.ZERO)
                    .pollInterval(fibonacci(TimeUnit.SECONDS).offset(2))
                    .until(() -> {
                        try {
                            List<Map<String, Object>> rows = execute(ResultSetComposer.ROWS_COMPOSER, sqlQuery, params);
                            last.set(0, rows);
                            return !rows.isEmpty();
                        } catch (RuntimeException e) {
                            failure.add(e);
                            return true;
                        }
                    });
        } catch (ConditionTimeoutException e) {
            Log.warning("В БД '%s' за %d с не появились строки по запросу: %s. Параметры: %s"
                    .formatted(dbName, timeout.toSeconds(), oneLine(sqlQuery), Arrays.toString(params)));
        }
        if (!failure.isEmpty()) {
            throw failure.get(0);
        }
        return last.get(0);
    }

    /**
     * @return первое поле первой строки как строка; пустая строка, если строк нет
     */
    public String queryFirstField(String sqlQuery, Object... params) {
        logQuery(sqlQuery, params, true);
        return execute(ResultSetComposer.FIRST_ROW_FIRST_FIELD_COMPOSER, sqlQuery, params).toString();
    }

    /**
     * Опрашивает БД, пока запрос не вернёт строки.
     *
     * @return первое поле первой строки как строка; по таймауту — пустая строка и warning в лог
     */
    public String awaitFirstField(String sqlQuery, Duration timeout, Object... params) {
        List<Map<String, Object>> rows = awaitRows(sqlQuery, timeout, params);
        return rows.isEmpty() ? "" : String.valueOf(rows.get(0).values().iterator().next());
    }

    /* ---------------------------------------------------------------------------------------------- */

    private <T> T execute(ResultSetComposer<T> composer, String sqlQuery, Object... params) {
        T result = composer.createResultStorage();
        try (Connection connection = dataSource.get().getConnection();
             PreparedStatement statement = prepare(connection, sqlQuery, params);
             ResultSet resultSet = statement.executeQuery()) {
            composer.composeLines(result, resultSet);
        } catch (SQLException e) {
            throw sqlError(e, sqlQuery, params);
        }
        return result;
    }

    private static PreparedStatement prepare(Connection connection, String sqlQuery, Object... params) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sqlQuery);
        try {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
        return statement;
    }

    private RuntimeException sqlError(SQLException e, String sqlQuery, Object... params) {
        return new RuntimeException("Ошибка SQL в БД '%s': %s. Запрос: %s. Параметры: %s"
                .formatted(dbName, e.getMessage(), oneLine(sqlQuery), Arrays.toString(params)), e);
    }

    private void logQuery(String sqlQuery, Object[] params, boolean info) {
        String message = "Отправляем запрос в бд '%s' запрос - '%s'%s".formatted(dbName, oneLine(sqlQuery),
                params.length == 0 ? "" : ", параметры " + Arrays.toString(params));
        if (info) {
            Log.info(message);
        } else {
            Log.debug(message);
        }
    }

    private static String oneLine(String sqlQuery) {
        return sqlQuery.replaceAll("\\s+", " ").trim();
    }
}
