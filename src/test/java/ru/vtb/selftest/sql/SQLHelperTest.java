package ru.vtb.selftest.sql;

import org.h2.jdbcx.JdbcDataSource;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.utils.sql.Database;
import ru.vtb.core.utils.sql.SQLHelper;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.testng.Assert.*;

/**
 * SQLHelper на H2 в памяти — без стенда.
 */
public class SQLHelperTest {

    private SQLHelper sql;
    private ScheduledExecutorService scheduler;

    @BeforeMethod
    public void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:selftest-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        sql = new SQLHelper("selftest_db", dataSource);
        sql.executeUpdate("create table device (id bigint primary key, atm_id varchar(20), active boolean)");
        scheduler = Executors.newSingleThreadScheduledExecutor();
    }

    @AfterMethod(alwaysRun = true)
    public void tearDown() {
        scheduler.shutdownNow();
    }

    @Test(groups = {"selftest"}, description = "Пустой результат — не ошибка: пустой список и пустая строка")
    public void emptyResultIsNotAnError() {
        assertEquals(sql.query("select * from device"), List.of());
        assertEquals(sql.queryQuiet("select * from device"), List.of());
        assertEquals(sql.queryFirstField("select atm_id from device"), "");
    }

    @Test(groups = {"selftest"}, description = "query возвращает строки, queryFirstField — первое поле первой строки")
    public void queryReturnsRows() {
        sql.executeUpdate("insert into device values (1, 'ATM1', true)");
        List<Map<String, Object>> rows = sql.query("select atm_id, active from device");
        assertEquals(rows.size(), 1);
        assertEquals(rows.get(0).get("ATM_ID"), "ATM1");
        assertEquals(sql.queryFirstField("select atm_id from device"), "ATM1");
    }

    @Test(groups = {"selftest"}, description = "Параметры Long и Boolean уходят в SQL, а не в таймаут или флаг лога")
    public void longAndBooleanAreSqlParameters() {
        sql.executeUpdate("insert into device values (?, ?, ?)", 5L, "ATM5", Boolean.TRUE);
        sql.executeUpdate("insert into device values (?, ?, ?)", 6L, "ATM6", Boolean.FALSE);
        assertEquals(sql.query("select atm_id from device where id = ?", 5L).get(0).get("ATM_ID"), "ATM5");
        assertEquals(sql.query("select atm_id from device where active = ?", false).get(0).get("ATM_ID"), "ATM6");
        assertEquals(sql.queryFirstField("select atm_id from device where id = ?", 6L), "ATM6");
    }

    @Test(groups = {"selftest"}, description = "Ошибка SQL в select — исключение с именем БД, запросом и параметрами")
    public void selectErrorIsReported() {
        RuntimeException e = expectThrows(RuntimeException.class,
                () -> sql.query("select missing_column\n  from device where id = ?", 7L));
        String message = e.getMessage();
        assertTrue(message.startsWith("Ошибка SQL в БД 'selftest_db': "), message);
        assertTrue(message.contains("Запрос: select missing_column from device where id = ?"), message);
        assertTrue(message.contains("Параметры: [7]"), message);
        assertTrue(e.getCause() instanceof SQLException, "cause: " + e.getCause());
    }

    @Test(groups = {"selftest"}, description = "Ошибка SQL в executeUpdate — исключение (раньше только Log.error)")
    public void updateErrorIsReported() {
        sql.executeUpdate("insert into device values (1, 'ATM1', true)");
        RuntimeException e = expectThrows(RuntimeException.class,
                () -> sql.executeUpdate("insert into device values (?, 'DUP', true)", 1L));
        assertTrue(e.getMessage().contains("Ошибка SQL в БД 'selftest_db'"), e.getMessage());
        assertTrue(e.getMessage().contains("Параметры: [1]"), e.getMessage());
        assertTrue(e.getCause() instanceof SQLException);
    }

    @Test(groups = {"selftest"}, description = "awaitRows находит строку, появившуюся во время ожидания")
    public void awaitRowsWaitsForRow() {
        scheduler.schedule(() -> sql.executeUpdate("insert into device values (2, 'LATE', true)"), 300, TimeUnit.MILLISECONDS);
        List<Map<String, Object>> rows = sql.awaitRows("select atm_id from device where id = ?", Duration.ofSeconds(10), 2L);
        assertEquals(rows.get(0).get("ATM_ID"), "LATE");
        assertEquals(sql.awaitFirstField("select atm_id from device where id = ?", Duration.ofSeconds(10), 2L), "LATE");
    }

    @Test(groups = {"selftest"}, description = "Таймаут ожидания — не ошибка: пустой результат")
    public void awaitRowsTimeoutReturnsEmpty() {
        assertEquals(sql.awaitRows("select * from device where id = ?", Duration.ofSeconds(1), 99L), List.of());
        assertEquals(sql.awaitFirstField("select atm_id from device where id = ?", Duration.ofSeconds(1), 99L), "");
    }

    @Test(groups = {"selftest"}, description = "Ошибка SQL во время ожидания — сразу исключение, не таймаут")
    public void awaitRowsSqlErrorFailsImmediately() {
        long start = System.nanoTime();
        RuntimeException e = expectThrows(RuntimeException.class,
                () -> sql.awaitRows("select * from no_such_table", Duration.ofSeconds(30)));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) < 0, "должно упасть сразу");
        assertTrue(e.getMessage().contains("NO_SUCH_TABLE") || e.getMessage().contains("no_such_table"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Таймаут 0 — один запрос без ожидания (как раньше)")
    public void zeroTimeoutQueriesOnce() {
        long start = System.nanoTime();
        assertEquals(sql.awaitRows("select * from device", Duration.ZERO), List.of());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(1)) < 0);
    }

    @Test(groups = {"selftest"}, description = "URL БД не зависит от завершающего '/' в db.uri")
    public void jdbcUrlIgnoresTrailingSlash() {
        String expected = "jdbc:postgresql://host:5432/batm_clearing";
        assertEquals(Database.BATM_CLEARING.jdbcUrl("jdbc:postgresql://host:5432/"), expected);
        assertEquals(Database.BATM_CLEARING.jdbcUrl("jdbc:postgresql://host:5432"), expected);
        assertEquals(Database.BATM_CLEARING.jdbcUrl("jdbc:postgresql://host:5432//"), expected);
        assertEquals(Database.BATM_CLEARING.jdbcUrl(" jdbc:postgresql://host:5432/ "), expected);
        expectThrows(IllegalStateException.class, () -> Database.BATM_CLEARING.jdbcUrl(" "));
    }

    @Test(groups = {"selftest"}, description = "Логин и ключ пароля БД — как было в switch SQLHelper")
    public void loginAndPasswordKeys() {
        assertEquals(Database.SOLAR.getLogin(), "solar_admin");
        assertEquals(Database.SOLAR.getPasswordKey(), "db.password");
        assertEquals(Database.BATM_BIN.getDbName(), "batm_bin_file");
        assertEquals(Database.BATM_BIN.getLogin(), "batm_bin_file_admin");
        assertEquals(Database.BATM_ACC_ROUTE_PP.getPasswordKey(), "db.batm.acc.route.password");
        assertEquals(Database.BATM_SIOR_PRODUCT_ACC.getPasswordKey(), "db.batm.sior,product.acc.password");
        assertEquals(Database.values().length, 14);
    }
}
