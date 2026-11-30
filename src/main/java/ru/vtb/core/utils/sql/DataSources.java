package ru.vtb.core.utils.sql;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import ru.vtb.core.common.EnvConstants;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Пулы соединений HikariCP: один DataSource на БД, создаётся при первом обращении.
 * Закрываются в ISuiteListener.onFinish ({@link #closeAll()}); следующий сьют в той же JVM создаст их заново.
 * Этот же DataSource предназначен для Hibernate.
 * <p>
 * Необязательный ключ: db.pool.max.size (по умолчанию 5) — максимум соединений в пуле одной БД.
 */
public final class DataSources {

    private static final int DEFAULT_MAX_POOL_SIZE = 5;
    private static final Map<Database, HikariDataSource> POOLS = new ConcurrentHashMap<>();

    private DataSources() {
    }

    public static DataSource get(Database database) {
        return POOLS.computeIfAbsent(database, DataSources::create);
    }

    private static HikariDataSource create(Database database) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("batm-" + database.getDbName());
        config.setJdbcUrl(database.jdbcUrl(EnvConstants.DB_URI));
        config.setUsername(database.getLogin());
        config.setPassword(EnvConstants.getEncryptedProperty(database.getPasswordKey()));
        config.setMaximumPoolSize(maxPoolSize());
        config.setMinimumIdle(0);
        return new HikariDataSource(config);
    }

    private static int maxPoolSize() {
        String value = EnvConstants.getProperty("db.pool.max.size");
        if (value == null || value.isBlank()) {
            return DEFAULT_MAX_POOL_SIZE;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Некорректное значение 'db.pool.max.size': '%s'".formatted(value), e);
        }
    }

    /**
     * Закрывает все созданные пулы.
     */
    public static void closeAll() {
        List<HikariDataSource> pools = new ArrayList<>(POOLS.values());
        POOLS.clear();
        pools.forEach(HikariDataSource::close);
    }
}
