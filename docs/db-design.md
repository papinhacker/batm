# Дизайн слоя БД на Hibernate ORM (BATM)

Каркас для постепенного перехода проверок БД с `DBHelper` (`Map<String, Object>` и строковые имена колонок)
на entity и репозитории — по аналогии с Kafka-слоем (docs/kafka-design.md): модель вместо Map, ожидание
с понятной ошибкой, вложения в Allure, жизненный цикл в `TestNGListener`.

Entity для реальных таблиц генерирует пользователь (JPA Buddy или аналог) на контуре. DDL и данных стенда
в репозитории нет: каркас не знает ни одной реальной таблицы, проверяется офлайн на тестовых entity.
Статус перехода по БД — docs/db-migration-status.md.

| Kafka-слой | Слой БД |
|---|---|
| `KafkaTopic` + класс модели | entity в пакете `ru.vtb.core.db.entity.<бд>` |
| `KafkaRuntimeRegistry` (старт/стоп в листенере) | `SessionFactories` (лениво; закрытие в листенере) |
| `KafkaHelper.await(topic, Class, Described, timeout)` | `BaseRepository.await(поставщик, условие, timeout)` |
| `Described` — условие с описанием | `Where` — HQL-условие с параметрами и описанием; `Described` для `Predicate` |
| `KafkaSearch.Reporter` → Allure | то же: найденная запись и история — вложения Allure |
| ошибка старта кластера роняет прогон | `-Ddb.validate=true`: расхождения entity со схемой — одним списком |

---

## 0. Текущее состояние

- `SQLHelper` (после #10/#11): пулы HikariCP на БД (`ru.vtb.core.utils.sql.DataSources`), enum `Database`
  (14 БД), явные ошибки SQL, параметры `?` как нетипизированные литералы. Этот же `DataSource` отдаётся Hibernate.
- `DBHelper`: 76 public-методов на 12 БД, 13 без вызовов; результаты — `Map<String, Object>`, тесты достают поля
  по строковым именам колонок. Подробно — docs/db-migration-status.md.
- Образец ожидания записи с историей состояний: `BatmDpStreamingTests.awaitOutboxRecord`
  (Awaitility, история изменений строки, при таймауте `Assert.fail` со всеми увиденными состояниями).
- Каркас реализован (`ru.vtb.core.db`, Hibernate 6.6.59.Final в pom); entity реальных таблиц нет.
  Практическая инструкция — docs/db-howto.md.

### 0.1 Зависимости — что проверено

| Артефакт | Версия | Maven Central | Зеркало `batm-at-maven-proxy-group` |
|---|---|---|---|
| `org.hibernate.orm:hibernate-core` | 6.6.59.Final (последняя 6.x) | есть | **не проверено** |
| транзитивно: `jakarta.persistence-api` 3.1.0, `jakarta.transaction-api` 2.0.1, `jboss-logging` 3.5.0, `hibernate-commons-annotations` 7.0.3, `jandex` 3.2.0, `classmate` 1.5.1, `byte-buddy` 1.17.8, `jakarta.xml.bind-api` 4.0.0, `jaxb-runtime` 4.0.2, `antlr4-runtime` | из pom hibernate-core | есть | **не проверено** |
| `com.zaxxer:HikariCP` | 7.0.2 | есть (уже в pom) | **не проверено** |
| `com.fasterxml.jackson.datatype:jackson-datatype-jsr310` | `${jackson.version}` | есть | **не проверено** |

Зеркало из `src/main/resources/settings.xml` из этой среды недоступно (прокси отвечает 403), поэтому его
содержимое я не проверял. Проверка на стороне контура — вопрос 4 (раздел 9).

- `hibernate-hikaricp` не нужен: Hibernate получает готовый `DataSource`, пул им не управляет.
- `jackson-datatype-jsr310` нужен для вложений в Allure: без него Jackson не сериализует `LocalDateTime`,
  `OffsetDateTime` и другие типы времени, которые JPA Buddy ставит для колонок timestamp/date.
- Fat-jar (`ru/vtb/core/common/test_runners/assembly.xml`) распаковывает все зависимости в один jar, и одноимённые
  `META-INF/services/*` при этом перезаписываются, а не сливаются. Hibernate регистрирует часть сервисов через
  `ServiceLoader`, поэтому в дескриптор добавляется
  `<containerDescriptorHandlers><containerDescriptorHandler><handlerName>metaInf-services</handlerName>…`.
  После сборки проверяется, что сервисы Hibernate в fat-jar на месте (раздел 8).

---

## 1. SessionFactory на БД (требование 1)

Новый пакет `ru.vtb.core.db`:

```java
public final class SessionFactories {
    /** Фабрика БД (обёртка над SessionFactory); создаётся при первом обращении. Нет entity — IllegalStateException. */
    public static DbSessionFactory get(Database database);
    /** Есть ли entity для БД (без создания фабрики). */
    public static boolean hasEntities(Database database);
    /** Закрывает созданные фабрики (TestNGListener.onFinish). */
    public static void closeAll();
}
```

- **Лениво.** `ConcurrentHashMap.computeIfAbsent`, как `DataSources`. БД без entity фабрику не получает. Вызов
  репозитория такой БД падает с «Для БД '<бд>' нет entity в пакете ru.vtb.core.db.entity.<бд>».
- **Программно, без persistence.xml.**
  `StandardServiceRegistryBuilder` → `MetadataSources.addAnnotatedClass(...)` для классов из сканера (раздел 3)
  → `buildMetadata().buildSessionFactory()`.
- **DataSource.** `AvailableSettings.DATASOURCE = DataSources.get(database)` — тот же пул HikariCP, что у SQLHelper.
- **Настройки (фиксированные):**
  - `hibernate.hbm2ddl.auto=none` — всегда, ключом не переопределяется;
  - кэш второго уровня и кэш запросов выключены;
  - `hibernate.session_factory.statement_inspector` — `Log.debug(sql)` для каждого SQL;
  - диалект определяется по метаданным JDBC.
- **Закрытие.** `TestNGListener.onFinish`: `KafkaRuntimeRegistry.stop()` → `SessionFactories.closeAll()` →
  `DataSources.closeAll()` (в finally-цепочке). Фабрика держит ссылку на пул, поэтому закрывается раньше пула.
  Следующий сьют в той же JVM лениво создаст обе заново.
- **Для selftest.** Отдельный экземпляр с базовым пакетом и своим `DataSource`, как
  `SQLHelper(String, DataSource)`. Тестовые entity лежат в `ru.vtb.selftest.db.entity.*`, не в `ru.vtb.core.db.entity`.

---

## 2. Проверка маппинга: `-Ddb.validate=true` (требование 2)

- По умолчанию выключено. Схему не меняет никогда: `hbm2ddl.auto` у фабрик всегда `none`.
- Штатный `hbm2ddl.auto=validate` падает на **первом** расхождении. Нужен полный список, поэтому:
  - те же правила, что у валидатора Hibernate: нет таблицы; нет колонки; тип колонки несовместим
    (`Dialect.equivalentTypes` / имя типа); нет последовательности для `@SequenceGenerator`;
  - сравнение идёт по модели entity (`Metadata`) и метаданным БД, прочитанным через `DatabaseInformation` Hibernate
    (`DatabaseMetaData` JDBC — только чтение, без DDL);
  - ошибки не прерывают обход: собираются в список по всем БД, у которых есть entity.
- **Риск.** `DatabaseInformation` — SPI Hibernate (`org.hibernate.tool.schema.extract.spi`), между минорными
  версиями может меняться. Запасной вариант — сравнение напрямую через `DatabaseMetaData.getColumns`.
  Обе реализации проверяются selftest-ом на Testcontainers PostgreSQL (раздел 8).
- **Когда.** В `TestNGListener.onStart`, после старта Kafka, до первого теста.
- **Вывод.** Один список в лог и во вложение Allure «БД: расхождения entity со схемой», вида:
  `batm_outbox: Instruction (batm_outbox.instruction): колонка 'status' — в entity varchar, в БД int4`.
- Падать ли прогону при расхождениях — вопрос 5.

---

## 3. Пакеты и автоматическая регистрация entity (требование 3)

- **Пакет БД:** `ru.vtb.core.db.entity.<бд>` вместе с подпакетами. Что именно стоит на месте `<бд>` — вопрос 1.
- **Сканер** `EntityScanner` в `ru.vtb.core.db`, без новых зависимостей:
  - `ClassLoader.getResources("ru/vtb/core/db/entity/<бд>/")` (путь пакета);
  - `file:` — обход каталога (запуск из IDE и `mvn test`);
  - `jar:` — обход записей jar с этим префиксом (fat-jar на CI);
  - загружает классы без инициализации (`Class.forName(name, false, loader)`);
  - берёт классы с `@Entity`, `@Embeddable`, `@MappedSuperclass`, `@Converter`.
  - Пустой пакет — пустой список, и фабрика не создаётся.
  - Два класса с одинаковым `@Entity(name)` в одной БД — ошибка с именами обоих классов.
- **Проверка из fat-jar:** selftest собирает временный jar из тестовых entity и ищет в нём через `URLClassLoader`.
  После `mvn package` — ручная проверка `jar tf` (раздел 8).

### 3.1 Что JPA Buddy генерирует кроме `@Entity` и как каркас с этим живёт без Spring

| Что генерируется | Без Spring | Что делаем |
|---|---|---|
| Spring Data-репозитории (`interface XRepository extends JpaRepository<X, Long>`) | не компилируются: `spring-data-jpa` в проекте нет | не генерировать или не класть в репозиторий. Их место занимают `BaseRepository` и конкретные репозитории (раздел 4) |
| Lombok: `@Getter`, `@Setter`, `@ToString`, иногда `@NoArgsConstructor`, `@RequiredArgsConstructor` | Lombok уже в pom | работает как есть. `@Data` и `@EqualsAndHashCode` на entity нежелательны: JPA Buddy и так их не ставит |
| `equals`/`hashCode` через `Hibernate.getClass(...)` и id | работает | история в `await` от них не зависит: сравниваются снимки полей (раздел 4) |
| составной ключ: `@EmbeddedId` + `@Embeddable XId implements Serializable` (или `@IdClass`) | работает | `ID` репозитория — класс ключа: `BaseRepository<X, XId>`. `@Embeddable` регистрируется сканером |
| Bean Validation: `@NotNull`, `@Size` (`jakarta.validation.constraints`) | не компилируется без `jakarta.validation-api` | выключить в настройках JPA Buddy или добавить API (без реализации, проверки не запускаются) — вопрос 3 |
| `@JdbcTypeCode(SqlTypes.JSON)` для json/jsonb | Hibernate сам берёт Jackson с classpath | работает |
| `@ColumnDefault`, `@Lob`, `@Enumerated`, типы `OffsetDateTime`/`Instant`/`UUID`/`BigDecimal` | работает | — |
| `@GeneratedValue` + `@SequenceGenerator` | работает | вставок через репозиторий нет, но последовательность проверяется при `db.validate` |
| связи `@ManyToOne(fetch = LAZY)`, `@OneToMany` | ленивую связь нельзя дочитать: запись читается в `StatelessSession`, сессия закрыта сразу после вызова | рекомендую генерировать без связей (внешний ключ — обычное поле) — вопрос 2 |
| `@Table(name, schema)` | работает | для таблиц вне схемы по умолчанию (`batm_outbox.instruction`, `batm_outbox.msg_content_0`) схема обязательна — вопрос 7 |
| DTO и проекции, `@Query` | не используются | не класть |

---

## 4. Базовый репозиторий (требование 4)

```java
public abstract class BaseRepository<T, ID> {
    protected BaseRepository(Database database, Class<T> type);

    public Optional<T> findById(ID id);
    /** 0 строк — empty; больше одной — ошибка с условием и числом строк */
    public Optional<T> findOne(Where where);
    public List<T> findAll(Where where);

    /** Ждёт состояния записи; история — все различающиеся увиденные состояния */
    public Seen<T> await(Supplier<Optional<T>> supplier, Predicate<T> condition, Duration timeout);

    /** update ... set <атрибуты> where <id> = :id; ровно одна строка, иначе ошибка */
    public void update(ID id, Map<String, Object> attributes);
}

/** HQL-условие по атрибутам entity + именованные параметры + описание для логов и ошибок */
public record Where(String hql, Map<String, Object> params, String description) {
    public static Where of(String hql, Object... nameValuePairs);  // описание по умолчанию: hql + параметры
}

public record Seen<T>(T last, List<T> history) { }
```

Конкретный репозиторий таблицы пишу я, когда перевожу тесты; entity не трогаю:

```java
public class InstructionRepository extends BaseRepository<Instruction, UUID> {
    public InstructionRepository() { super(Database.BATM_OUTBOX, Instruction.class); }

    public Optional<Instruction> findByInstructionId(String instructionId) {
        return findOne(Where.of("instructionId = :id", "id", instructionId));
    }
}
// в тесте
Seen<Instruction> seen = instructions.await(() -> instructions.findByInstructionId(id),
        Described.of("status=" + DB_ACCEPTED, i -> DB_ACCEPTED.equals(i.getStatus())), timeout);
```

- **Чтение без кэша.** Каждый вызов открывает свою `StatelessSession` и закрывает её: нет кэша первого уровня,
  нет dirty checking, а второй уровень выключен глобально. Каждый опрос в `await` видит актуальную строку.
- **HQL или Criteria.** Основной путь — HQL-условие (`Where`): имена атрибутов проверяет Hibernate при разборе,
  опечатка даёт ошибку с именем атрибута, а не пустой результат. Для сложных случаев в наследнике доступен
  `protected List<T> query(Function<StatelessSession, List<T>>)` (Criteria API).
- **`await` (по образцу `awaitOutboxRecord`):**
  - Awaitility `pollInSameThread`, фиксированный интервал 200 мс, как в `awaitOutboxRecord`: при растущем
    интервале промежуточные состояния записи пропускались бы;
  - поставщик вернул empty — ждём дальше;
  - история пополняется, только когда **снимок полей** (дерево Jackson) отличается от последнего — `equals` entity
    сравнивает только id и для этого не годится;
  - исключение поставщика или условия (ошибка SQL, ошибка маппинга) — сразу, без ожидания;
  - таймаут — `AssertionError`: «Не дождались <Entity> (<описание условия>) в БД '<бд>' за N с.
    Наблюдаемые состояния (k): …», и вложение Allure с историей;
  - описание условия — `Described.describe(condition)`, тот же класс, что у Kafka.
- **`update` по ключу.** HQL `update <Entity> e set e.<атрибут> = :v… where e.<id> = :id` в своей транзакции.
  Меняются только названные колонки, а не вся строка: так не затирается то, что сервис записал между чтением и
  записью, и поведение совпадает с нынешними `update ... set <колонка>` в DBHelper. Обновлено не ровно 1 строка —
  ошибка (транзакция откатывается). Имена атрибутов проверяет Hibernate. Вопрос 6.
- **Логи и Allure:**
  - SQL — `Log.debug` (StatementInspector);
  - HQL с параметрами — `Log.info`, как запросы SQLHelper;
  - найденная запись (`findById`/`findOne`/`await`) — вложение Allure «БД: <бд>.<Entity> (<условие>)» в JSON;
  - Jackson сериализует по полям; связи не сериализуются (вопрос 2).
- **Ошибки не глотаются.** Исключения Hibernate и JDBC оборачиваются в `RuntimeException` с БД, entity, HQL и
  параметрами (как `SQLHelper.sqlError`) и сохраняют cause.

---

## 5. Сосуществование с DBHelper (требование 5)

1. DBHelper и SQLHelper не меняются ради нового слоя.
2. Есть entity для таблицы — новые проверки только через репозиторий; новых методов DBHelper для неё не добавляем.
   Это уже записано в CLAUDE.md, раздел «Конвенции».
3. Тест на такую таблицу переводится целиком: поля проверяются геттерами entity, а не `row.get("колонка")`.
   Хелперы теста вроде `awaitOutboxRecord` заменяются на `BaseRepository.await`.
4. Метод DBHelper удаляется в том PR, где исчез его последний вызов — включая вызовы из генераторов, DTO и
   `ru.vtb.tools.PrepareEnvironmentTool`. Там же обновляется docs/db-migration-status.md.
5. Подготовку данных (генераторы, `TransactionDto`, `SemiTransaction`, `PrepareEnvironmentTool`) переводим
   после тестов той же БД. Это не проверки, но правило 4 удаления касается и их.
6. Архивные тесты не переводятся (по CLAUDE.md). Если они держат метод DBHelper, метод остаётся.

---

## 6. Порядок перехода

1. **Каркас** (раздел 8): зависимости, `SessionFactories`, `EntityScanner`, `BaseRepository`, `Where`, `Seen`,
   валидация, закрытие в листенере. Selftest — на тестовых entity. Реальных entity нет.
2. **Пилотная БД** (вопрос 8):
   - пользователь генерирует entity её таблиц и кладёт в `ru.vtb.core.db.entity.<бд>`;
   - прогон с `-Ddb.validate=true` на ift;
   - я пишу репозитории и перевожу тесты, удаляю ставшие ненужными методы DBHelper.
   Предлагаю BATM_OUTBOX: 2 таблицы, 10 вызовов, все в `BatmDpStreamingTests`, есть `awaitOutboxRecord`.
3. Остальные БД по одной, в порядке, который назовёт пользователь. Один PR — одна БД.

---

## 7. Что каркас сознательно не делает

- Не создаёт и не меняет схему (`hbm2ddl.auto=none`; валидация только читает метаданные).
- Не вставляет и не удаляет строки через репозиторий: в DBHelper таких операций нет, кроме
  `BatmAccRouteS3.truncateTransactions` (останется SQL, пока не решим иначе).
- Не генерирует entity и не правит сгенерированные.
- Не вводит Spring.

---

## 8. План реализации и проверки (после ответов на вопросы)

1. pom: `hibernate-core` 6.6.59.Final, `jackson-datatype-jsr310`. В `assembly.xml` — `metaInf-services`.
2. `ru.vtb.core.db`: `EntityScanner`, `SessionFactories`, `SchemaCheck` (сбор расхождений), `BaseRepository`,
   `Where`, `Seen`. В `TestNGListener`: валидация в `onStart` по `-Ddb.validate`, `closeAll` в `onFinish`.
3. Selftest (`mvn -q test -Pselftest`), тестовые entity в `ru.vtb.selftest.db.entity.*`:
   - сканер: каталог, временный jar, пустой пакет, подпакеты, `@Embeddable`, дубль имени entity;
   - H2: фабрика не создаётся без entity; `findById`, `findOne` (0, 1, >1), `findAll`;
   - `await`: запись появляется во время ожидания; история меняющихся состояний; таймаут с историей в тексте;
     ошибка SQL сразу;
   - `update`: одна колонка, 0 строк — ошибка; лог SQL через StatementInspector;
   - Testcontainers PostgreSQL: валидация собирает все расхождения (нет таблицы, нет колонки, неверный тип,
     нет последовательности) одним списком и не меняет схему. Без Docker тест пропускается.
4. `mvn -q clean package -DskipTests`; в fat-jar есть `META-INF/services` Hibernate и классы
   `ru/vtb/core/db/**`.
5. CLAUDE.md: короткий раздел «Как добавить entity для БД» (по образцу раздела про Kafka-кластер).

---

## 9. Вопросы

### Решения при реализации каркаса (30.11.2026)

Ответов на вопросы ниже не было, поэтому каркас сделан по предложенным вариантам. Если ответ другой, это меняется точечно:
- вопрос 1 — пакет `ru.vtb.core.db.entity.<константа Database в нижнем регистре>`;
- вопрос 2 — связи технически не запрещены, но в снимках, логах и вложениях не читаются (`"<связь>"`);
  рекомендация в docs/db-howto.md — генерировать без связей;
- вопрос 3 — в docs/db-howto.md: без Spring Data, без Bean Validation, Lombok `@Getter`/`@Setter`;
- вопрос 4 — Hibernate 6.6.59.Final и jackson-datatype-jsr310 взяты из Maven Central; **наличие в зеркале
  по-прежнему не проверено**;
- вопрос 5 — `-Ddb.validate=true` выводит все расхождения одним списком и роняет прогон, как ошибка старта Kafka;
- вопрос 6 — `update(id, Map<атрибут, значение>)` меняет только названные колонки; обновлений без ключа нет;
- вопрос 7 — схема задаётся в `@Table(schema = …)` у entity (`hibernate.default_schema` не используется);
- вопросы 8 и 9 — не решались: пилотная БД не выбрана, методы DBHelper без вызовов не удалялись;
- вопрос 10 — entity кладутся в `src/main/java`.

### Исходные вопросы

1. **Имя пакета БД.** `ru.vtb.core.db.entity.<бд>`, где `<бд>`:
   - константа enum в нижнем регистре (`batm_bin`, `batm_transactions_agr_srv`) — однозначно соответствует
     `Database`, предлагаю этот вариант;
   - или имя БД (`batm_bin_file`).
   Различаются они только у `BATM_BIN`, у остальных 13 совпадают.
2. **Связи в entity.** Генерировать без `@ManyToOne`/`@OneToMany` (внешний ключ — обычное поле)? С ленивыми
   связями после закрытия сессии получим `LazyInitializationException`. Если связи нужны — только EAGER или
   join fetch в конкретном репозитории.
3. **Настройки JPA Buddy:**
   - Spring Data-репозитории — выключить генерацию?
   - Bean Validation (`@NotNull`/`@Size`) — выключить или добавить `jakarta.validation-api`?
   - какие аннотации Lombok он ставит у вас (`@Getter`/`@Setter`/`@ToString`)?
4. **Зеркало артефактов.** Есть ли в `batm-at-maven-proxy-group` `hibernate-core` 6.6.59.Final с транзитивными
   зависимостями (таблица 0.1) и `jackson-datatype-jsr310`? Проверить на контуре:
   `mvn -s src/main/resources/settings.xml dependency:get -Dartifact=org.hibernate.orm:hibernate-core:6.6.59.Final`.
   Если 6.6.59 нет — какая 6.x есть?
5. **`-Ddb.validate=true` нашёл расхождения.** Ронять весь прогон (как недоступный Kafka-кластер) или вывести
   список и продолжить?
6. **`update`.** Подходит ли обновление только названных колонок (HQL `update … set … where id`) вместо записи
   всей entity? Нужны ли обновления не по ключу? Сейчас `updateSendingMessageZodDate`,
   `updateTimeStartInManagementZod` и `setCurrentBankDate` обновляют таблицу без where.
7. **Схемы.** Таблицы `batm_outbox` лежат в схеме `batm_outbox`. Генерирует ли JPA Buddy `@Table(schema = …)`,
   или задать схему по умолчанию на БД (`hibernate.default_schema`), и где её хранить?
8. **Пилотная БД.** BATM_OUTBOX (предлагаю) или другая? Нужен список её таблиц, для которых вы сгенерируете entity.
9. **13 методов DBHelper без вызовов** (docs/db-migration-status.md). Удалить сейчас по правилу 5 или оставить до
   перевода их БД?
10. **Куда кладёте entity.** `src/main/java` (попадают в fat-jar и доступны генераторам из `src/main`) — так?
