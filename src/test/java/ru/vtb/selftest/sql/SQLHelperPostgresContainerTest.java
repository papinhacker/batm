package ru.vtb.selftest.sql;

import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.utils.sql.SQLHelper;
import ru.vtb.selftest.support.DockerSupport;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.*;

/**
 * Параметры SQLHelper для БД стенда — нетипизированные литералы: на настоящем PostgreSQL (Testcontainers)
 * сравнение колонок uuid, numeric, timestamp, bool со строковым параметром {@code ?} работает так же, как
 * с литералом {@code '...'} в тексте запроса. Без Docker тесты пропускаются.
 */
public class SQLHelperPostgresContainerTest {

    private static final String IMAGE = "postgres:16-alpine";
    private static final String ID = "6f1c1b2e-8d4a-4c7e-9a51-0b7d2f3e4a10";
    private static final String OTHER_ID = "0a7e3c55-1111-4b2c-8d3e-9f0a1b2c3d4e";

    private PostgreSQLContainer postgres;
    private PGSimpleDataSource dataSource;
    /** как у БД стенда: new SQLHelper(Database) */
    private SQLHelper sql;

    @BeforeClass(alwaysRun = true)
    public void startPostgres() {
        DockerSupport.requireDocker();
        postgres = new PostgreSQLContainer(DockerImageName.parse(IMAGE));
        postgres.start();
        dataSource = new PGSimpleDataSource();
        dataSource.setUrl(postgres.getJdbcUrl());
        dataSource.setUser(postgres.getUsername());
        dataSource.setPassword(postgres.getPassword());
        sql = SQLHelper.withUntypedParameters("selftest_pg", dataSource);
    }

    @AfterClass(alwaysRun = true)
    public void stopPostgres() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @BeforeMethod
    public void createTable() {
        sql.executeUpdate("drop table if exists typed_values");
        sql.executeUpdate("""
                create table typed_values (
                    id uuid primary key,
                    amount numeric(12, 2),
                    created timestamp,
                    active bool,
                    code varchar(20)
                )
                """);
        sql.executeUpdate("insert into typed_values values ('%s', 100.50, '2024-01-02 03:04:05', true, 'A\"1\\,x')".formatted(ID));
        sql.executeUpdate("insert into typed_values values ('%s', 7, '2024-05-06 07:08:09', false, 'B2')".formatted(OTHER_ID));
    }

    private List<Map<String, Object>> literal(String column, String value) {
        return sql.query("select id::text as id from typed_values where %s = '%s'".formatted(column, value));
    }

    private List<Map<String, Object>> parameter(String column, String value) {
        return sql.query("select id::text as id from typed_values where %s = ?".formatted(column), value);
    }

    @Test(groups = {"selftest"}, description = "uuid, numeric, timestamp, bool = ? со строкой — тот же результат, что с литералом")
    public void stringParameterBehavesLikeLiteral() {
        String[][] cases = {
                {"id", ID},
                {"amount", "100.5"},
                {"amount", "100.50"},
                {"created", "2024-01-02 03:04:05"},
                {"created", "2024-01-02T03:04:05"},
                {"active", "true"},
                {"active", "T"},
                {"active", "t"},
                {"active", "F"},
                {"code", "B2"},
        };
        for (String[] c : cases) {
            List<Map<String, Object>> expected = literal(c[0], c[1]);
            assertEquals(expected.size(), 1, "литерал %s = '%s' должен найти одну строку".formatted(c[0], c[1]));
            assertEquals(parameter(c[0], c[1]), expected, "%s = ? с '%s'".formatted(c[0], c[1]));
        }
    }

    @Test(groups = {"selftest"}, description = "Нечисловые параметры (Long, Boolean) тоже уходят литералом — String.valueOf")
    public void nonStringValuesAreSentAsLiterals() {
        assertEquals(sql.query("select code from typed_values where amount = ?", 7L).get(0).get("code"), "B2");
        assertEquals(sql.query("select code from typed_values where active = ?", false).get(0).get("code"), "B2");
    }

    @Test(groups = {"selftest"}, description = "Некорректное значение — та же ошибка PostgreSQL, что и для литерала")
    public void invalidValueFailsLikeLiteral() {
        RuntimeException asLiteral = expectThrows(RuntimeException.class, () -> literal("id", "not-a-uuid"));
        RuntimeException asParameter = expectThrows(RuntimeException.class, () -> parameter("id", "not-a-uuid"));
        assertTrue(asParameter.getCause() instanceof SQLException);
        assertEquals(((SQLException) asParameter.getCause()).getSQLState(), ((SQLException) asLiteral.getCause()).getSQLState());
        assertTrue(asParameter.getMessage().contains("invalid input syntax for type uuid"), asParameter.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Почему не setString: типизированный varchar-параметр с колонкой uuid — ошибка")
    public void typedVarcharParameterWouldFail() {
        SQLHelper typed = new SQLHelper("selftest_pg_typed", dataSource);
        RuntimeException e = expectThrows(RuntimeException.class,
                () -> typed.query("select * from typed_values where id = ?", ID));
        assertTrue(e.getMessage().contains("operator does not exist: uuid = character varying"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Список для IN — col = ANY(?): uuid, varchar с кавычкой, \\ и запятой; пустой список — нет строк")
    public void listParameterWithAny() {
        List<Map<String, Object>> uuids = sql.query("select code from typed_values where id = ANY(?) order by code",
                List.of(ID, OTHER_ID));
        assertEquals(uuids.size(), 2);
        List<Map<String, Object>> codes = sql.query("select id::text as id from typed_values where code = ANY(?)",
                List.of("A\"1\\,x", "nope"));
        assertEquals(codes, List.of(Map.of("id", ID)));
        assertEquals(sql.query("select * from typed_values where id = ANY(?)", List.of()), List.of());
    }

    @Test(groups = {"selftest"}, description = "update с параметрами timestamp и bool, like с % в параметре")
    public void updateAndLike() {
        sql.executeUpdate("update typed_values set created = ?, active = ? where id = ?", "2020-01-01 10:10:10", "F", ID);
        assertEquals(sql.queryFirstField("select created::text from typed_values where id = ?", ID), "2020-01-01 10:10:10");
        assertEquals(sql.queryFirstField("select active::text from typed_values where id = ?", ID), "false");
        assertEquals(sql.queryFirstField("select code from typed_values where id::text like ?", "%" + OTHER_ID.substring(9, 13) + "%"), "B2");
    }

    @Test(groups = {"selftest"}, description = "null-параметр — понятная ошибка до запроса (раньше подставлялась строка 'null')")
    public void nullParameterIsRejected() {
        IllegalArgumentException e = expectThrows(IllegalArgumentException.class,
                () -> sql.query("select * from typed_values where code = ?", (Object) null));
        assertTrue(e.getMessage().startsWith("Параметр 1 запроса в БД 'selftest_pg' — null"), e.getMessage());
        expectThrows(IllegalArgumentException.class,
                () -> sql.query("select * from typed_values where code = ANY(?)", java.util.Arrays.asList("a", null)));
    }
}
