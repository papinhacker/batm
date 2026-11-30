package ru.vtb.core.db;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.qameta.allure.Allure;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import org.hibernate.SessionFactory;
import org.hibernate.StatelessSession;
import org.hibernate.Transaction;
import org.hibernate.query.MutationQuery;
import org.hibernate.query.SelectionQuery;
import ru.vtb.core.common.Log;
import ru.vtb.core.utils.kafka.Described;
import ru.vtb.core.utils.sql.Database;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Базовый репозиторий entity одной БД (docs/db-design.md, раздел 4).
 * <ul>
 *     <li>каждый вызов — своя {@link StatelessSession}: нет кэша первого уровня и dirty checking, кэш второго
 *     уровня выключен — каждый запрос (и каждый опрос {@link #await}) читает актуальную строку;</li>
 *     <li>HQL с параметрами — Log.info, SQL — Log.debug ({@link DbSessionFactory}); найденная запись — вложение Allure;</li>
 *     <li>ошибки Hibernate/JDBC — RuntimeException с БД, entity, запросом и параметрами (cause сохраняется).</li>
 * </ul>
 * Конкретный репозиторий таблицы:
 * <pre>
 * public class InstructionRepository extends BaseRepository&lt;Instruction, UUID&gt; {
 *     public InstructionRepository() { super(Database.BATM_OUTBOX, Instruction.class); }
 *     public Optional&lt;Instruction&gt; findByInstructionId(String id) {
 *         return findOne(Where.of("instructionId = :id", "id", id));
 *     }
 * }
 * </pre>
 *
 * @param <T>  entity
 * @param <ID> тип ключа (для составного ключа — класс @Embeddable/@IdClass)
 */
public abstract class BaseRepository<T, ID> {

    /** Интервал опроса в {@link #await} — как в awaitOutboxRecord: чаще, чтобы увидеть промежуточные состояния. */
    public static final Duration POLL_INTERVAL = Duration.ofMillis(200);

    private static final Pattern ATTRIBUTE_NAME = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");
    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
    /** Внутри await: запросы поставщика пишутся в Log.debug и не прикладываются к Allure на каждом опросе. */
    private static final ThreadLocal<Boolean> POLLING = ThreadLocal.withInitial(() -> false);

    private final String dbName;
    private final Supplier<SessionFactory> sessionFactory;
    private final Class<T> type;

    /**
     * Репозиторий entity БД стенда: SessionFactory — {@link SessionFactories#get(Database)}.
     */
    protected BaseRepository(Database database, Class<T> type) {
        this(database.getDbName(), () -> SessionFactories.get(database).sessionFactory(), type);
    }

    /**
     * Для офлайн-тестов: своя фабрика (своя БД и свой пакет entity).
     */
    protected BaseRepository(DbSessionFactory factory, Class<T> type) {
        this(factory.dbName(), factory::sessionFactory, type);
    }

    private BaseRepository(String dbName, Supplier<SessionFactory> sessionFactory, Class<T> type) {
        this.dbName = dbName;
        this.sessionFactory = sessionFactory;
        this.type = Objects.requireNonNull(type);
    }

    /* ------------------------------------------ чтение ------------------------------------------ */

    public Optional<T> findById(ID id) {
        Objects.requireNonNull(id, "id");
        String description = "id = " + id;
        logQuery("find %s by id".formatted(entityName()), Map.of("id", id));
        Optional<T> found = Optional.ofNullable(read(description, "find by id", Map.of("id", id), s -> s.get(type, id)));
        found.ifPresent(entity -> attachFound(entity, description));
        return found;
    }

    /**
     * @return единственная запись по условию; пустой Optional — записей нет
     * @throws IllegalStateException если записей больше одной
     */
    public Optional<T> findOne(Where where) {
        List<T> rows = select(where);
        if (rows.size() > 1) {
            throw new IllegalStateException("В БД '%s' найдено %d записей %s по условию '%s', ожидалась не больше одной"
                    .formatted(dbName, rows.size(), entityName(), where.description()));
        }
        Optional<T> found = rows.stream().findFirst();
        found.ifPresent(entity -> attachFound(entity, where.description()));
        return found;
    }

    /**
     * @return все записи по условию (пустой список — записей нет)
     */
    public List<T> findAll(Where where) {
        List<T> rows = select(where);
        if (!rows.isEmpty() && !POLLING.get()) {
            attach("БД '%s': %s (%s), записей: %d".formatted(dbName, entityName(), where.description(), rows.size()),
                    toJson(rows.stream().map(this::snapshot).toList()));
        }
        return rows;
    }

    /**
     * Произвольный запрос (например, Criteria API) в своей StatelessSession — для наследников.
     */
    protected <R> R query(String description, Function<StatelessSession, R> action) {
        logQuery(description, Map.of());
        return read(description, description, Map.of(), action);
    }

    private List<T> select(Where where) {
        String hql = "from %s where %s".formatted(entityName(), where.hql());
        logQuery(hql, where.params());
        return read(where.description(), hql, where.params(), session -> {
            SelectionQuery<T> query = session.createSelectionQuery(hql, type);
            where.params().forEach(query::setParameter);
            return query.getResultList();
        });
    }

    /* ------------------------------------------ ожидание ------------------------------------------ */

    /**
     * Опрашивает поставщика, пока запись не удовлетворит условию (по образцу awaitOutboxRecord).
     * <ul>
     *     <li>пустой Optional — записи пока нет, ждём дальше;</li>
     *     <li>история — каждое новое состояние записи (сравниваются значения полей, а не equals entity);</li>
     *     <li>исключение поставщика или условия — сразу, без ожидания;</li>
     *     <li>таймаут — AssertionError с условием и всеми увиденными состояниями (+ вложение Allure).</li>
     * </ul>
     *
     * @param supplier  запрос записи, обычно метод этого репозитория ({@code () -> findById(id)})
     * @param condition условие; описание для логов — {@link Described#of}
     */
    public Seen<T> await(Supplier<Optional<T>> supplier, Predicate<T> condition, Duration timeout) {
        Objects.requireNonNull(supplier, "supplier");
        Objects.requireNonNull(condition, "condition");
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout должен быть больше нуля: " + timeout);
        }
        String description = Described.describe(condition);
        Log.step("Ждём в БД '%s' запись %s: %s".formatted(dbName, entityName(), description));
        List<T> history = new ArrayList<>();
        List<JsonNode> snapshots = new ArrayList<>();
        List<Throwable> failure = new ArrayList<>();
        boolean matched = false;
        boolean outerPolling = POLLING.get();
        POLLING.set(true);
        try {
            Awaitility.await()
                    .pollInSameThread()
                    .atMost(timeout)
                    .pollDelay(Duration.ZERO)
                    .pollInterval(POLL_INTERVAL)
                    .until(() -> {
                        try {
                            Optional<T> current = supplier.get();
                            if (current.isEmpty()) {
                                return false;
                            }
                            T entity = current.get();
                            JsonNode snapshot = snapshot(entity);
                            if (snapshots.isEmpty() || !snapshots.get(snapshots.size() - 1).equals(snapshot)) {
                                snapshots.add(snapshot);
                                history.add(entity);
                            }
                            return condition.test(entity);
                        } catch (RuntimeException | Error e) {
                            failure.add(e);
                            return true;
                        }
                    });
            matched = failure.isEmpty();
        } catch (ConditionTimeoutException e) {
            // ниже — AssertionError с историей
        } finally {
            POLLING.set(outerPolling);
        }
        if (!failure.isEmpty()) {
            Throwable error = failure.get(0);
            if (error instanceof Error e) {
                throw e;
            }
            throw (RuntimeException) error;
        }
        String historyJson = toJson(snapshots);
        if (!matched) {
            attach("БД '%s': %s — увиденные состояния (условие не выполнено)".formatted(dbName, entityName()), historyJson);
            throw new AssertionError("Не дождались записи %s (%s) в БД '%s' за %d с. Наблюдаемые состояния записи (%d): %s"
                    .formatted(entityName(), description, dbName, timeout.toSeconds(), snapshots.size(),
                            snapshots.isEmpty() ? "запись не появилась" : oneLine(snapshots)));
        }
        if (snapshots.size() > 1) {
            attach("БД '%s': %s — история состояний (%d)".formatted(dbName, entityName(), snapshots.size()), historyJson);
        }
        T last = history.get(history.size() - 1);
        attachFound(last, description);
        return new Seen<>(last, history);
    }

    /* ------------------------------------------ изменение ------------------------------------------ */

    /**
     * Обновляет указанные атрибуты записи по ключу: {@code update <Entity> set <атрибуты> where <id> = :id}
     * в своей транзакции. Меняются только перечисленные колонки (не вся строка). Обновлено не ровно 1 строка —
     * откат и IllegalStateException.
     *
     * @param attributes имя атрибута entity → новое значение (null — NULL в колонке)
     */
    public void update(ID id, Map<String, ?> attributes) {
        Objects.requireNonNull(id, "id");
        if (attributes == null || attributes.isEmpty()) {
            throw new IllegalArgumentException("Не заданы атрибуты для обновления %s по id = %s".formatted(entityName(), id));
        }
        String idAttribute = idAttribute();
        StringJoiner set = new StringJoiner(", ");
        Map<String, Object> params = new LinkedHashMap<>();
        int i = 0;
        for (Map.Entry<String, ?> attribute : attributes.entrySet()) {
            if (!ATTRIBUTE_NAME.matcher(attribute.getKey()).matches()) {
                throw new IllegalArgumentException("Некорректное имя атрибута '%s' для обновления %s".formatted(attribute.getKey(), entityName()));
            }
            set.add("e.%s = :p%d".formatted(attribute.getKey(), i));
            params.put("p" + i, attribute.getValue());
            i++;
        }
        params.put("id", id);
        String hql = "update %s e set %s where e.%s = :id".formatted(entityName(), set, idAttribute);
        Log.info("Hibernate: обновляем в бд '%s': %s, параметры %s".formatted(dbName, hql, params));
        int updated = read("update by id = " + id, hql, params, session -> {
            Transaction transaction = session.beginTransaction();
            try {
                MutationQuery query = session.createMutationQuery(hql);
                params.forEach(query::setParameter);
                int count = query.executeUpdate();
                if (count != 1) {
                    transaction.rollback();
                    return count;
                }
                transaction.commit();
                return count;
            } catch (RuntimeException e) {
                if (transaction.isActive()) {
                    transaction.rollback();
                }
                throw e;
            }
        });
        if (updated != 1) {
            throw new IllegalStateException("Обновление %s в БД '%s' по id = %s затронуло %d строк, ожидалась одна (изменения откатаны)"
                    .formatted(entityName(), dbName, id, updated));
        }
    }

    /* ------------------------------------------ служебное ------------------------------------------ */

    public Class<T> entityType() {
        return type;
    }

    public String dbName() {
        return dbName;
    }

    /**
     * @return имя entity в HQL
     */
    protected String entityName() {
        return metamodel().getName();
    }

    private EntityType<T> metamodel() {
        try {
            return sessionFactory.get().getMetamodel().entity(type);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Класс %s не зарегистрирован как entity БД '%s' (проверьте пакет entity)"
                    .formatted(type.getName(), dbName), e);
        }
    }

    private String idAttribute() {
        EntityType<T> entity = metamodel();
        if (!entity.hasSingleIdAttribute()) {
            throw new IllegalStateException("У %s ключ из нескольких атрибутов (@IdClass): update по ключу не поддерживается, "
                    .formatted(entityName()) + "используйте @EmbeddedId");
        }
        return entity.getId(entity.getIdType().getJavaType()).getName();
    }

    private <R> R read(String description, String query, Map<String, ?> params, Function<StatelessSession, R> action) {
        try (StatelessSession session = sessionFactory.get().openStatelessSession()) {
            return action.apply(session);
        } catch (PersistenceException | IllegalArgumentException e) {
            throw new RuntimeException("Ошибка Hibernate в БД '%s' (%s, %s): %s. Запрос: %s. Параметры: %s"
                    .formatted(dbName, type.getSimpleName(), description, e.getMessage(), query, params), e);
        }
    }

    private void logQuery(String query, Map<String, ?> params) {
        String message = "Hibernate: запрос в бд '%s' - '%s'%s".formatted(dbName, query,
                params.isEmpty() ? "" : ", параметры " + params);
        if (POLLING.get()) {
            Log.debug(message);
        } else {
            Log.info(message);
        }
    }

    /**
     * Снимок значений полей entity: базовые и встроенные атрибуты; связи не читаются (ленивые связи вне сессии
     * недоступны) и помечаются как "<связь>".
     */
    private JsonNode snapshot(T entity) {
        Map<String, Object> values = new TreeMap<>();
        for (Attribute<? super T, ?> attribute : metamodel().getAttributes()) {
            values.put(attribute.getName(), attribute.isAssociation() || attribute.isCollection()
                    ? "<связь>"
                    : readMember(attribute.getJavaMember(), entity));
        }
        return JSON.valueToTree(values);
    }

    private static Object readMember(Member member, Object entity) {
        try {
            if (member instanceof Field field) {
                field.setAccessible(true);
                return field.get(entity);
            }
            if (member instanceof Method method) {
                method.setAccessible(true);
                return method.invoke(entity);
            }
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("Не удалось прочитать %s у %s".formatted(member.getName(), entity.getClass().getName()), e);
        }
        throw new IllegalStateException("Неподдерживаемый способ доступа к атрибуту: " + member);
    }

    private void attachFound(T entity, String description) {
        if (!POLLING.get()) {
            attach("БД '%s': %s (%s)".formatted(dbName, entityName(), description), toJson(snapshot(entity)));
        }
    }

    private static void attach(String name, String json) {
        Allure.addAttachment(name, "application/json", json, ".json");
    }

    private static String toJson(Object value) {
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Не удалось сериализовать запись для вложения: " + e.getMessage(), e);
        }
    }

    private static String oneLine(List<JsonNode> snapshots) {
        return snapshots.toString();
    }
}
