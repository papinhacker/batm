package ru.vtb.core.db;

import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import ru.vtb.core.common.Log;

import javax.sql.DataSource;
import java.util.List;

/**
 * SessionFactory одной БД: программная настройка (без persistence.xml) поверх готового DataSource.
 * <ul>
 *     <li>{@code hibernate.hbm2ddl.auto=none} всегда — Hibernate не меняет схему (переопределить нельзя);</li>
 *     <li>кэш второго уровня и кэш запросов выключены;</li>
 *     <li>каждый SQL — в Log.debug (StatementInspector).</li>
 * </ul>
 */
public final class DbSessionFactory implements AutoCloseable {

    private final String dbName;
    private final List<Class<?>> mappedClasses;
    private final StandardServiceRegistry registry;
    private final Metadata metadata;
    private final SessionFactory sessionFactory;

    private DbSessionFactory(String dbName, List<Class<?>> mappedClasses, StandardServiceRegistry registry,
                             Metadata metadata, SessionFactory sessionFactory) {
        this.dbName = dbName;
        this.mappedClasses = mappedClasses;
        this.registry = registry;
        this.metadata = metadata;
        this.sessionFactory = sessionFactory;
    }

    /**
     * @param dbName        имя БД (для логов и ошибок)
     * @param dataSource    пул соединений (Hibernate его не закрывает)
     * @param mappedClasses классы из {@link EntityScanner}; хотя бы один @Entity
     */
    public static DbSessionFactory build(String dbName, DataSource dataSource, List<Class<?>> mappedClasses) {
        if (mappedClasses.stream().noneMatch(c -> c.isAnnotationPresent(jakarta.persistence.Entity.class))) {
            throw new IllegalStateException("Для БД '%s' нет ни одного @Entity: SessionFactory не создаётся".formatted(dbName));
        }
        StatementInspector sqlLog = sql -> {
            Log.debug("Hibernate SQL в бд '%s': %s".formatted(dbName, sql));
            return sql;
        };
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.DATASOURCE, dataSource)
                .applySetting(AvailableSettings.HBM2DDL_AUTO, "none")
                .applySetting(AvailableSettings.JAKARTA_HBM2DDL_DATABASE_ACTION, "none")
                .applySetting(AvailableSettings.USE_SECOND_LEVEL_CACHE, false)
                .applySetting(AvailableSettings.USE_QUERY_CACHE, false)
                .applySetting(AvailableSettings.STATEMENT_INSPECTOR, sqlLog)
                .build();
        try {
            MetadataSources sources = new MetadataSources(registry);
            mappedClasses.forEach(sources::addAnnotatedClass);
            Metadata metadata = sources.buildMetadata();
            SessionFactory sessionFactory = metadata.buildSessionFactory();
            Log.info("Hibernate: SessionFactory для БД '%s', классов маппинга: %d".formatted(dbName, mappedClasses.size()));
            return new DbSessionFactory(dbName, List.copyOf(mappedClasses), registry, metadata, sessionFactory);
        } catch (RuntimeException e) {
            StandardServiceRegistryBuilder.destroy(registry);
            throw new IllegalStateException("Не удалось создать SessionFactory для БД '%s' (классы: %s): %s"
                    .formatted(dbName, mappedClasses.stream().map(Class::getName).toList(), e.getMessage()), e);
        }
    }

    public String dbName() {
        return dbName;
    }

    public List<Class<?>> mappedClasses() {
        return mappedClasses;
    }

    public SessionFactory sessionFactory() {
        return sessionFactory;
    }

    Metadata metadata() {
        return metadata;
    }

    StandardServiceRegistry registry() {
        return registry;
    }

    /**
     * Расхождения entity со схемой БД (только чтение метаданных); пустой список — расхождений нет.
     */
    public List<String> validateSchema() {
        return SchemaValidation.validate(this);
    }

    @Override
    public void close() {
        sessionFactory.close();
    }
}
