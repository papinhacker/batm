# Как перевести проверки БД на entity

Практическая инструкция к слою `ru.vtb.core.db`. Как он устроен и почему — в docs/db-design.md,
что уже переведено — в docs/db-migration-status.md.

## 1. Куда класть сгенерированные entity

```
src/main/java/ru/vtb/core/db/entity/<бд>/...
```

- `<бд>` — константа `ru.vtb.core.utils.sql.Database` в нижнем регистре: `batm_outbox`, `batm_devices`,
  `batm_transactions_agr_srv`. Внимание: для `BATM_BIN` это `batm_bin`, а не имя БД `batm_bin_file`.
  Пакет БД можно узнать вызовом `SessionFactories.entityPackage(Database.X)`.
- Подпакеты разрешены и регистрируются вместе с основным пакетом.
- Регистрируются автоматически: классы с `@Entity`, `@Embeddable` (составные ключи), `@MappedSuperclass`,
  `@Converter`. Прочие классы в пакете игнорируются. Ничего никуда вписывать не нужно.
- Класс маппинга в `ru.vtb.core.db.entity`, но вне пакета какой-либо БД — ошибка с именем класса.
- `src/main/java` выбран потому, что так entity попадают в fat-jar и доступны генераторам данных в `src/main`.
- Пока у БД нет ни одного `@Entity`, SessionFactory для неё не создаётся и к БД через Hibernate никто не обращается.

## 2. Настройки JPA Buddy (или другого генератора)

Названия пунктов меню зависят от версии JPA Buddy. Важен результат:

| Что | Как должно быть |
|---|---|
| API | `jakarta.persistence.*` (не `javax.persistence`). В проекте Hibernate 6.6 и jakarta.persistence 3.1 |
| Spring Data | **не генерировать** репозитории (`JpaRepository`): Spring в проекте нет, они не скомпилируются. Вместо них — `BaseRepository` (раздел 3) |
| Bean Validation | **выключить** `@NotNull`/`@Size` (`jakarta.validation`): API нет в зависимостях, не скомпилируется |
| Lombok | `@Getter`, `@Setter` (можно `@ToString` без связей). Не использовать `@Data` и `@EqualsAndHashCode` на entity |
| Связи | **не генерировать** `@ManyToOne`/`@OneToMany`: внешний ключ оставить обычным полем (`private UUID agreementId`). Репозиторий читает в `StatelessSession`, ленивую связь потом не дочитать |
| Имена | явные `@Table(name = …, schema = …)` и `@Column(name = …)`. Схема обязательна для таблиц не в `public`, например `@Table(name = "instruction", schema = "batm_outbox")` |
| Составной ключ | `@EmbeddedId` + `@Embeddable` класс ключа (`implements Serializable`, equals/hashCode). `@IdClass` работает на чтение, но `update` по ключу его не поддерживает |
| Типы | `uuid` → `UUID`, `numeric` → `BigDecimal`, `timestamp` → `LocalDateTime`, `timestamptz` → `OffsetDateTime`, `bool` → `Boolean`, `json`/`jsonb` → `@JdbcTypeCode(SqlTypes.JSON)` |
| Генераторы id | `@GeneratedValue`/`@SequenceGenerator` можно оставить: вставок через репозиторий нет, но `db.validate` проверит, что последовательность есть |

Entity после генерации не правим вручную. Если не хватает таблицы или поля — догенерировать.

## 3. Репозиторий на основе BaseRepository

Один репозиторий на entity, рядом со слоем: `src/main/java/ru/vtb/core/db/repository/<бд>/`.

```java
package ru.vtb.core.db.repository.batm_outbox;

public class InstructionRepository extends BaseRepository<Instruction, UUID> {

    public InstructionRepository() {
        super(Database.BATM_OUTBOX, Instruction.class);
    }

    /** поиск по уникальному id, а не по сумме или имени файла */
    public Optional<Instruction> findByInstructionId(String instructionId) {
        return findOne(Where.of("instructionId = :id", "id", instructionId));
    }
}
```

Что есть в `BaseRepository<T, ID>`:

| Метод | Что делает |
|---|---|
| `findById(ID)` | `Optional`; для составного ключа ID — объект `@Embeddable` |
| `findOne(Where)` | `Optional`; больше одной записи — `IllegalStateException` |
| `findAll(Where)` | список (пустой — записей нет) |
| `await(Supplier<Optional<T>>, Predicate<T>, Duration)` | ждёт нужного состояния записи, возвращает `Seen<T>(last, history)` |
| `update(ID, Map<String, ?>)` | `update … set <атрибуты> where <id> = :id`: меняются только названные колонки, ровно 1 строка, иначе откат и ошибка |
| `query(описание, session -> …)` | protected: свой запрос в `StatelessSession` (Criteria API) |

- **`Where`** — HQL-условие по **атрибутам entity** (имена полей Java, не колонок) и именованные параметры:
  `Where.of("status = :s and amount > :min", "s", "NEW", "min", BigDecimal.TEN)`. Опечатка в атрибуте — ошибка
  с его именем, а не пустой результат. Для null пишите `is null` в условии.
- **Без кэша.** Каждый вызов — своя `StatelessSession`, поэтому изменение строки сервисом видно следующему
  запросу и следующему опросу `await`.
- **Логи и Allure:**
  - HQL с параметрами — `Log.info`;
  - SQL — `Log.debug`;
  - найденная запись — вложение Allure в JSON;
  - внутри `await` запросы пишутся в debug и не прикладываются на каждом опросе.

Пример `await` (вместо `awaitOutboxRecord` из BatmDpStreamingTests):

```java
Seen<Instruction> seen = instructions.await(
        () -> instructions.findByInstructionId(instructionId),
        Described.of("status=" + DB_ACCEPTED, i -> DB_ACCEPTED.equals(i.getStatus())),
        Duration.ofSeconds(long_timeout));
Instruction row = seen.last();          // запись в нужном состоянии
List<Instruction> history = seen.history();  // все различающиеся состояния, начиная с первого увиденного
softAssertNull(row.getSentToDp(), "Поле sent_to_dp должно быть NULL");
```

- **Опрос** — каждые 200 мс. История пополняется, когда меняется значение любого поля.
- **Таймаут** — `AssertionError` «Не дождались записи <Entity> (<условие>) в БД '<бд>' за N с. Наблюдаемые
  состояния записи (k): …» и вложение с историей.
- **Ошибка запроса** (SQL, неизвестный атрибут) роняет тест сразу, без ожидания.

Правила перехода (docs/db-design.md, раздел 5):
- есть entity — новые проверки только через репозиторий;
- тест переводится целиком;
- метод DBHelper удаляется в том PR, где пропал его последний вызов;
- в том же PR обновляется docs/db-migration-status.md.

## 4. Проверка маппинга на ift: `-Ddb.validate=true`

```bash
java -Dcenv=test -Ddb.validate=true -jar auto-testing-1.0-fat-tests.jar TestXML/API/<сьют>.xml
```

Остальные `-D` — те же, что при обычном запуске, включая ключ расшифровки паролей.

- При старте сьюта (после старта Kafka, до первого теста) entity **всех** БД, у которых они есть, сравниваются
  с реальной схемой. Правила — как у `hbm2ddl.auto=validate`: нет таблицы, нет колонки, несовместимый тип,
  нет последовательности. Читаются только метаданные: Hibernate схему не меняет никогда (`hbm2ddl.auto=none`,
  даже если кто-то передаст `-Dhibernate.hbm2ddl.auto`).
- Все расхождения выводятся одним списком, затем прогон падает:

  ```
  Расхождения entity со схемой БД (3):
   - БД 'batm_outbox': Instruction (таблица batm_outbox.instruction): колонка 'stauts' не найдена
   - БД 'batm_outbox': Instruction (таблица batm_outbox.instruction): колонка 'amount' — несовместимый тип: Schema-validation: wrong column type encountered in column [amount] in table [batm_outbox.instruction]; found [numeric (Types#NUMERIC)], but expecting [integer (Types#INTEGER)]
   - БД 'batm_outbox': Transaction (таблица batm_outbox.transaction): таблица не найдена
  ```

- Без расхождений — «Маппинг entity совпадает со схемой БД», и сьют идёт дальше как обычно. Подойдёт любой сьют.
- По умолчанию проверка выключена. Её стоит запускать после каждой генерации entity и при подозрении, что схема
  на контуре поменялась.

## 5. Офлайн-проверка каркаса

```bash
mvn -q test -Pselftest
```

Пакет `ru.vtb.selftest.db`:
- **EntityScannerTest** (без Docker): поиск в каталоге, а также в jar с записями каталогов и без них.
- **SessionFactoriesTest** (без Docker): имена пакетов, отсутствие entity, флаг.
- **DbLayerPostgresContainerTest** (Testcontainers `postgres:16-alpine`; таблицы создаёт SQL-скрипт теста):
  регистрация по пакету, `findById`, `await` видит изменение строки, сделанное другим соединением,
  `update`, `db.validate` находит нарочно неверную колонку. Без Docker пропускается.
