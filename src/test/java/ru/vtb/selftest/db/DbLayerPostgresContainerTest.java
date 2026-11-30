package ru.vtb.selftest.db;

import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import ru.vtb.core.db.DbSessionFactory;
import ru.vtb.core.db.EntityScanner;
import ru.vtb.core.db.Seen;
import ru.vtb.core.db.Where;
import ru.vtb.core.utils.kafka.Described;
import ru.vtb.selftest.db.entity.selftest_pg.SelftestRecord;
import ru.vtb.selftest.db.entity.selftest_pg.audit.SelftestAudit;
import ru.vtb.selftest.db.entity.selftest_pg.audit.SelftestAuditId;
import ru.vtb.selftest.support.DockerSupport;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.testng.Assert.*;

/**
 * Слой БД на настоящем PostgreSQL (Testcontainers, postgres с Docker Hub). Таблицы создаёт SQL-скрипт теста
 * (не Hibernate). Без Docker тесты пропускаются.
 */
public class DbLayerPostgresContainerTest {

    private static final String IMAGE = "postgres:16-alpine";
    private static final String ENTITY_PACKAGE = "ru.vtb.selftest.db.entity.selftest_pg";
    private static final String INVALID_ENTITY_PACKAGE = "ru.vtb.selftest.db.entity.selftest_pg_invalid";

    /** Схема тестовой БД — создаётся SQL, а не Hibernate */
    static final String SCHEMA_SQL = """
            create schema selftest;
            create table selftest.selftest_record (
                id uuid primary key,
                status varchar(20) not null,
                amount numeric(12, 2),
                updated_at timestamp,
                active boolean
            );
            create table selftest.selftest_audit (
                record_id uuid not null,
                seq integer not null,
                note varchar(100),
                primary key (record_id, seq)
            );
            """;

    private PostgreSQLContainer postgres;
    private DataSource dataSource;
    private DbSessionFactory factory;
    private SelftestRecordRepository records;
    private ScheduledExecutorService scheduler;

    @BeforeClass(alwaysRun = true)
    public void startPostgres() throws SQLException {
        DockerSupport.requireDocker();
        postgres = new PostgreSQLContainer(DockerImageName.parse(IMAGE));
        postgres.start();
        PGSimpleDataSource pg = new PGSimpleDataSource();
        pg.setUrl(postgres.getJdbcUrl());
        pg.setUser(postgres.getUsername());
        pg.setPassword(postgres.getPassword());
        setUp(pg);
    }

    /**
     * Создаёт схему SQL-скриптом и SessionFactory из пакета тестовых entity (вызывается и для другой БД вместо контейнера).
     */
    void setUp(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        execute(SCHEMA_SQL);
        factory = DbSessionFactory.build("selftest_pg", dataSource, EntityScanner.scan(ENTITY_PACKAGE));
        records = new SelftestRecordRepository(factory);
        scheduler = Executors.newSingleThreadScheduledExecutor();
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (factory != null) {
            factory.close();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    @BeforeMethod
    public void cleanTables() throws SQLException {
        execute("truncate selftest.selftest_record, selftest.selftest_audit");
    }

    /* --------------------------------- JDBC мимо Hibernate (другое соединение) --------------------------------- */

    private void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private UUID insertRecord(String status) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "insert into selftest.selftest_record values (?, ?, 100.50, '2024-01-02 03:04:05', true)")) {
            statement.setObject(1, id);
            statement.setString(2, status);
            statement.executeUpdate();
        }
        return id;
    }

    private void setStatus(UUID id, String status) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("update selftest.selftest_record set status = ? where id = ?")) {
            statement.setString(1, status);
            statement.setObject(2, id);
            assertEquals(statement.executeUpdate(), 1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private String statusViaJdbc(UUID id) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("select status from selftest.selftest_record where id = ?")) {
            statement.setObject(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return rs.getString(1);
            }
        }
    }

    private boolean tableExists(String table) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             ResultSet rs = connection.getMetaData().getTables(null, "selftest", table, null)) {
            return rs.next();
        }
    }

    /* ------------------------------------------------ тесты ------------------------------------------------ */

    @Test(groups = {"selftest"}, description = "Регистрация по пакету: @Entity пакета и подпакета и @Embeddable, без прочих классов")
    public void registersEntitiesFromPackage() {
        assertEquals(factory.mappedClasses(), List.of(SelftestRecord.class, SelftestAudit.class, SelftestAuditId.class));
        Set<String> entities = factory.sessionFactory().getMetamodel().getEntities().stream()
                .map(e -> e.getJavaType().getSimpleName()).collect(Collectors.toSet());
        assertEquals(entities, Set.of("SelftestRecord", "SelftestAudit"));
    }

    @Test(groups = {"selftest"}, description = "findById: поля строки, составной ключ, нет строки — пустой Optional")
    public void findById() throws SQLException {
        UUID id = insertRecord("NEW");
        SelftestRecord record = records.findById(id).orElseThrow();
        assertEquals(record.getStatus(), "NEW");
        assertEquals(record.getAmount(), new BigDecimal("100.50"));
        assertEquals(record.getUpdatedAt(), LocalDateTime.of(2024, 1, 2, 3, 4, 5));
        assertEquals(record.getActive(), Boolean.TRUE);
        assertTrue(records.findById(UUID.randomUUID()).isEmpty());

        execute("insert into selftest.selftest_audit values ('%s', 1, 'created')".formatted(id));
        AuditRepository audits = new AuditRepository(factory);
        assertEquals(audits.findById(new SelftestAuditId(id, 1)).orElseThrow().getNote(), "created");
        assertTrue(audits.findById(new SelftestAuditId(id, 2)).isEmpty());
    }

    @Test(groups = {"selftest"}, description = "Нет кэша: изменение строки другим соединением видно следующему запросу и await")
    public void awaitSeesChangeFromAnotherConnection() throws SQLException {
        UUID id = insertRecord("NEW");
        assertEquals(records.findById(id).orElseThrow().getStatus(), "NEW");
        setStatus(id, "PROCESSING");
        assertEquals(records.findById(id).orElseThrow().getStatus(), "PROCESSING", "повторное чтение не из кэша");

        scheduler.schedule(() -> setStatus(id, "DONE"), 1500, TimeUnit.MILLISECONDS);
        Seen<SelftestRecord> seen = records.await(() -> records.findById(id),
                Described.of("status=DONE", r -> "DONE".equals(r.getStatus())), Duration.ofSeconds(20));
        assertEquals(seen.last().getStatus(), "DONE");
        assertEquals(seen.history().stream().map(SelftestRecord::getStatus).toList(), List.of("PROCESSING", "DONE"));
    }

    @Test(groups = {"selftest"}, description = "await: таймаут — AssertionError с условием и увиденными состояниями")
    public void awaitTimeoutReportsHistory() throws SQLException {
        UUID id = insertRecord("NEW");
        AssertionError e = expectThrows(AssertionError.class, () -> records.await(() -> records.findById(id),
                Described.of("status=DONE", r -> "DONE".equals(r.getStatus())), Duration.ofSeconds(2)));
        assertTrue(e.getMessage().startsWith("Не дождались записи SelftestRecord (status=DONE) в БД 'selftest_pg' за 2 с. "
                + "Наблюдаемые состояния записи (1): "), e.getMessage());
        assertTrue(e.getMessage().contains("\"status\":\"NEW\""), e.getMessage());

        AssertionError absent = expectThrows(AssertionError.class, () -> records.await(() -> records.findById(UUID.randomUUID()),
                Described.of("любая", r -> true), Duration.ofSeconds(1)));
        assertTrue(absent.getMessage().endsWith("запись не появилась"), absent.getMessage());
    }

    @Test(groups = {"selftest"}, description = "await: ошибка запроса — сразу, не таймаут")
    public void awaitFailsImmediatelyOnQueryError() {
        long start = System.nanoTime();
        RuntimeException e = expectThrows(RuntimeException.class, () -> records.await(
                () -> records.findOne(Where.of("noSuchAttribute = :v", "v", 1)), Described.of("любая", r -> true),
                Duration.ofSeconds(30)));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) < 0, "должно упасть сразу");
        assertTrue(e.getMessage().startsWith("Ошибка Hibernate в БД 'selftest_pg' (SelftestRecord"), e.getMessage());
        assertTrue(e.getMessage().contains("noSuchAttribute"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "findOne/findAll по HQL-условию; больше одной записи в findOne — ошибка")
    public void findOneAndFindAll() throws SQLException {
        UUID first = insertRecord("NEW");
        insertRecord("NEW");
        UUID done = insertRecord("DONE");
        assertEquals(records.findByStatus("NEW").size(), 2);
        assertEquals(records.findOne(Where.of("status = :s", "s", "DONE")).orElseThrow().getId(), done);
        assertTrue(records.findOne(Where.of("status = :s", "s", "MISSING")).isEmpty());
        IllegalStateException e = expectThrows(IllegalStateException.class, () -> records.findOne(Where.of("status = :s", "s", "NEW")));
        assertTrue(e.getMessage().contains("найдено 2 записей SelftestRecord"), e.getMessage());
        assertEquals(records.findOne(Where.of("id = :id and active = true", "id", first)).orElseThrow().getId(), first);
    }

    @Test(groups = {"selftest"}, description = "update по ключу меняет только названные колонки; нет строки — ошибка")
    public void updateByKey() throws SQLException {
        UUID id = insertRecord("NEW");
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("status", "DONE");
        change.put("amount", null);
        records.update(id, change);
        assertEquals(statusViaJdbc(id), "DONE");
        SelftestRecord record = records.findById(id).orElseThrow();
        assertNull(record.getAmount());
        assertEquals(record.getUpdatedAt(), LocalDateTime.of(2024, 1, 2, 3, 4, 5), "прочие колонки не тронуты");

        IllegalStateException e = expectThrows(IllegalStateException.class,
                () -> records.update(UUID.randomUUID(), Map.of("status", "X")));
        assertTrue(e.getMessage().contains("затронуло 0 строк"), e.getMessage());
    }

    @Test(groups = {"selftest"}, description = "Проверка маппинга: верные entity — без расхождений")
    public void validMappingHasNoProblems() {
        assertEquals(factory.validateSchema(), List.of());
    }

    @Test(groups = {"selftest"}, description = "db.validate: все расхождения одним списком (неверная колонка, тип, таблица); схема не меняется")
    public void validationFindsAllProblems() throws SQLException {
        String previous = System.getProperty("hibernate.hbm2ddl.auto");
        System.setProperty("hibernate.hbm2ddl.auto", "create-drop");
        try (DbSessionFactory invalid = DbSessionFactory.build("selftest_pg", dataSource, EntityScanner.scan(INVALID_ENTITY_PACKAGE))) {
            assertFalse(tableExists("no_such_table"), "hbm2ddl всегда none, даже при -Dhibernate.hbm2ddl.auto");
            List<String> problems = invalid.validateSchema();
            String all = String.join("\n", problems);
            assertEquals(problems.size(), 3, all);
            assertTrue(all.contains("БД 'selftest_pg': SelftestRecordWrong (таблица selftest.selftest_record): колонка 'stauts' не найдена"), all);
            assertTrue(all.contains("SelftestRecordWrong (таблица selftest.selftest_record): колонка 'amount' — несовместимый тип"), all);
            assertTrue(all.contains("SelftestMissingTable (таблица selftest.no_such_table): таблица не найдена"), all);
            assertFalse(tableExists("no_such_table"), "проверка только читает метаданные");
            assertTrue(tableExists("selftest_record"));
        } finally {
            if (previous == null) {
                System.clearProperty("hibernate.hbm2ddl.auto");
            } else {
                System.setProperty("hibernate.hbm2ddl.auto", previous);
            }
        }
    }

    /**
     * Репозиторий с составным ключом.
     */
    static class AuditRepository extends ru.vtb.core.db.BaseRepository<SelftestAudit, SelftestAuditId> {
        AuditRepository(DbSessionFactory factory) {
            super(factory, SelftestAudit.class);
        }
    }
}
