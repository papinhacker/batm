package ru.vtb.core.db;

import ru.vtb.core.common.Log;
import ru.vtb.core.utils.sql.DataSources;
import ru.vtb.core.utils.sql.Database;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SessionFactory на каждую БД из {@link Database} (docs/db-design.md, раздел 1).
 * <ul>
 *     <li>entity БД — классы маппинга пакета {@code ru.vtb.core.db.entity.<константа Database в нижнем регистре>}
 *     и его подпакетов ({@link EntityScanner}); пакет просматривается один раз за JVM;</li>
 *     <li>фабрика создаётся лениво при первом обращении, поверх пула {@link DataSources#get(Database)};
 *     нет entity — фабрика не создаётся, обращение к ней — IllegalStateException;</li>
 *     <li>{@link #closeAll()} — в TestNGListener.onFinish до закрытия пулов.</li>
 * </ul>
 * Флаг {@code -Ddb.validate=true}: {@link #validateAll()} при старте прогона.
 */
public final class SessionFactories {

    public static final String ENTITY_BASE_PACKAGE = "ru.vtb.core.db.entity";
    public static final String VALIDATE_PROPERTY = "db.validate";

    private static final Map<Database, DbSessionFactory> FACTORIES = new ConcurrentHashMap<>();
    private static volatile Map<Database, List<Class<?>>> mappedClasses;

    private SessionFactories() {
    }

    /**
     * @return пакет entity БД, например {@code ru.vtb.core.db.entity.batm_outbox}
     */
    public static String entityPackage(Database database) {
        return ENTITY_BASE_PACKAGE + "." + database.name().toLowerCase(Locale.ROOT);
    }

    /**
     * @return классы маппинга БД (пустой список — entity нет)
     */
    public static List<Class<?>> mappedClasses(Database database) {
        return allMappedClasses().get(database);
    }

    public static boolean hasEntities(Database database) {
        return mappedClasses(database).stream().anyMatch(c -> c.isAnnotationPresent(jakarta.persistence.Entity.class));
    }

    /**
     * @return фабрика БД; создаётся при первом обращении
     * @throws IllegalStateException если для БД нет entity
     */
    public static DbSessionFactory get(Database database) {
        return FACTORIES.computeIfAbsent(database, db -> {
            if (!hasEntities(db)) {
                throw new IllegalStateException("Для БД '%s' нет entity в пакете %s: SessionFactory не создаётся"
                        .formatted(db.getDbName(), entityPackage(db)));
            }
            return DbSessionFactory.build(db.getDbName(), DataSources.get(db), mappedClasses(db));
        });
    }

    /**
     * @return true, если задан -Ddb.validate=true
     */
    public static boolean validationRequested() {
        return Boolean.parseBoolean(System.getProperty(VALIDATE_PROPERTY, "false").trim());
    }

    /**
     * Проверяет entity всех БД, у которых они есть, против реальной схемы (только чтение метаданных).
     * Все расхождения выводятся одним списком; если они есть — IllegalStateException со списком (прогон падает).
     */
    public static void validateAll() {
        List<Database> withEntities = Arrays.stream(Database.values()).filter(SessionFactories::hasEntities).toList();
        if (withEntities.isEmpty()) {
            Log.info("-D%s=true: entity нет ни для одной БД, проверять нечего".formatted(VALIDATE_PROPERTY));
            return;
        }
        Log.info("-D%s=true: проверка маппинга entity для БД %s".formatted(VALIDATE_PROPERTY,
                withEntities.stream().map(Database::getDbName).toList()));
        List<String> problems = new ArrayList<>();
        for (Database database : withEntities) {
            problems.addAll(get(database).validateSchema());
        }
        if (problems.isEmpty()) {
            Log.info("Маппинг entity совпадает со схемой БД");
            return;
        }
        String report = "Расхождения entity со схемой БД (%d):%n%s".formatted(problems.size(),
                String.join(System.lineSeparator(), problems.stream().map(p -> " - " + p).toList()));
        Log.error(report);
        throw new IllegalStateException(report);
    }

    /**
     * Закрывает созданные фабрики. Следующее обращение создаст их заново (пулы к тому времени тоже пересоздаются).
     */
    public static void closeAll() {
        List<DbSessionFactory> factories = new ArrayList<>(FACTORIES.values());
        FACTORIES.clear();
        RuntimeException failure = null;
        for (DbSessionFactory factory : factories) {
            try {
                factory.close();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static Map<Database, List<Class<?>>> allMappedClasses() {
        Map<Database, List<Class<?>>> result = mappedClasses;
        if (result == null) {
            synchronized (SessionFactories.class) {
                result = mappedClasses;
                if (result == null) {
                    result = groupByDatabase(EntityScanner.scan(ENTITY_BASE_PACKAGE));
                    mappedClasses = result;
                }
            }
        }
        return result;
    }

    static Map<Database, List<Class<?>>> groupByDatabase(List<Class<?>> classes) {
        Map<Database, List<Class<?>>> result = new EnumMap<>(Database.class);
        for (Database database : Database.values()) {
            String prefix = entityPackage(database) + ".";
            result.put(database, classes.stream().filter(c -> c.getName().startsWith(prefix)).toList());
        }
        Set<Class<?>> assigned = new HashSet<>();
        result.values().forEach(assigned::addAll);
        List<String> orphans = classes.stream().filter(c -> !assigned.contains(c)).map(Class::getName).toList();
        if (!orphans.isEmpty()) {
            throw new IllegalStateException(("Классы маппинга вне пакета какой-либо БД: %s. " +
                    "Пакет БД — %s.<константа Database в нижнем регистре>").formatted(orphans, ENTITY_BASE_PACKAGE));
        }
        return Collections.unmodifiableMap(result);
    }
}
