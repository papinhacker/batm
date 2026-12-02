# auto-testing (BATM)

Фреймворк автотестов для сервисов BATM. API тестируемых систем — Kafka, S3, PostgreSQL, немного REST. UI нет.

## Стек и запуск
- Java 21 (JDK 21+ на CI: Locale.of и др.), Maven, TestNG 7.4.0 (не обновлять без промпта 7.1 — ломается вложение лога в Allure),
  Allure, Jackson, Lombok, kafka-clients, AWS SDK v2 (S3), Awaitility.
- Ядро: src/main/java/ru/vtb/core. Тесты: src/test/java/ru/vtb/api/tests. Архив: ru.vtb.api.tests.archive (не запускается).
- CI: fat-jar (ru.vtb.core.common.test_runners.TestsRunner) на TeamCity, Jenkins и собственной CI. Исходники
  и src/*/resources лежат рядом с jar. Ничего специфичного для одной CI: только -D-свойства, файлы и код возврата.
- Окружения (-Dcenv): test = ИФТ (ift, стандартный тестовый контур) и preprod — разные контуры.
  Файл свойств preprod живёт только на своём контуре. dev мёртв.
- Kafka-кластеры: BATM, UASP, ODS (ru.vtb.core.data.static_data.KafkaCluster).

## Команды
- Сборка: mvn -q test-compile
- Офлайн-тесты фреймворка: mvn -q test (только ru.vtb.selftest; в fat-jar не попадают)
- Fat-jar: mvn -q package -DskipTests
- Вместо mvn можно ./mvnw (Maven 3.9.16 из зеркала). .mvn/maven.config подключает src/main/resources/settings.xml
  к любому запуску из каталога проекта; явный -s в командной строке его перекрывает.

## Ограничения среды
- Сетевого доступа к стендам (ift/preprod) нет. Не пытайся запускать тесты на стенде и не подбирай
  данные стенда (имена топиков, колонки, форматы) — спрашивай.
- Данных со стенда (DDL, выгрузки, логи) не будет — только код репозитория и ответы пользователя.
- Пароли лежат в properties в зашифрованном виде (ENC2, старые — DES); ключ тебе не дают — не проси его
  и не запускай SecretTool.

## Правила работы
- Меняй только то, что сказано в задаче. Не переформатируй и не переименовывай попутно.
- Исправляй сам код. Никаких обходных решений: скриптов рядом, обёрток поверх сломанного метода, отключения проверок.
- Не додумывай. Не хватает данных (ожидаемые значения, типы колонок, форматы сообщений, поведение
  сервиса) — остановись и спроси. Не подгоняй ожидаемые значения под фактические.
- Не ослабляй проверки, чтобы тест прошёл. Упавший тест после исправления фреймворка — возможный баг системы.
- Исключения не глотать: ошибка Kafka/S3/БД роняет тест с понятным сообщением.
- Никаких System.exit вне TestsRunner. Никаких Thread.sleep в тестах — только Awaitility.
- Архивные тесты не чинить и не мигрировать; если они не компилируются после изменений — скажи, не удаляй.
- В конце перечисли изменённые файлы и что нужно проверить на ift (какие сьюты).

## Конвенции
- Новый тест: @Test(groups = {"<имя-сервиса>"}) + @TmsLink("BATM-xxx"); однопоточные — доп. группа "serial".
- Поиск сообщений Kafka — по уникальному id (rrn, instructionId, messageId), не по имени файла и не по сумме.
- Проверки БД для таблиц, у которых есть entity, — только через репозитории (ru.vtb.core.db), а не через Map
  и строковые имена колонок. Нет entity — пока DBHelper.
- Entity БД генерирует пользователь (JPA Buddy) в ru.vtb.core.db.entity.<бд>. Не создавай и не меняй
  entity без прямой просьбы; не хватает таблицы или поля — скажи, что догенерировать.
- Hibernate никогда не меняет схему (hbm2ddl = none; проверка маппинга на стенде — -Ddb.validate=true).

## Как добавить новый Kafka-кластер
1. В properties каждого контура (test.properties в репозитории, preprod — на его контуре) добавить
   `kafka.<имя>.bootstrap.servers=...`. Необязательно: `kafka.<имя>.ssl.*` (truststore/keystore type, password,
   location) — чего нет, берётся у основного кластера `kafka.batm.ssl.*`; `kafka.<имя>.topic.prefix` — префикс
   имён топиков на контуре. Пароли — `ENC2:` (ru.vtb.tools.SecretTool encrypt, ключ `-Dekey`); переопределение —
   переменная окружения `AT_<КЛЮЧ>` (docs/preprod-migration.md, раздел про секреты).
2. Добавить константу в `ru.vtb.core.data.static_data.KafkaCluster`: `<ИМЯ>` (в ключах — `<имя>` в нижнем регистре).
3. Добавить топики в `KafkaTopic` с `KafkaCluster.<ИМЯ>` и моделью для десериализации (имя — без префикса контура).
4. Проверить: пустой bootstrap — кластер выключен (WARNING, его тесты падают с «не запущено чтение»);
   при старте прогон ждёт фиксации позиций всех партиций, недоступный кластер или несуществующий топик
   роняют весь прогон. Конфигурацию покрывает `mvn -q test` (KafkaClusterConfigTest).
5. В тестах искать только через `KafkaHelper.await` / `awaitAll` / `awaitRaw` / `assertNoMessage`
   (см. docs/kafka-design.md).

## Как перевести таблицу на entity (подробно — docs/db-howto.md)
1. Пользователь генерирует entity (JPA Buddy: jakarta.persistence, без Spring Data, без Bean Validation, без связей,
   `@Table(schema=…)` и `@Column(name=…)` явно) в `src/main/java/ru/vtb/core/db/entity/<константа Database в нижнем
   регистре>/` — регистрируются автоматически (@Entity, @Embeddable, @MappedSuperclass, @Converter).
2. Проверка маппинга на ift: обычный запуск сьюта + `-Ddb.validate=true` — все расхождения одним списком, прогон падает.
3. Репозиторий: `class XRepository extends BaseRepository<X, ID>` в `ru.vtb.core.db.repository.<бд>`, конструктор
   `super(Database.<БД>, X.class)`, поиск — `findOne(Where.of("атрибут = :p", "p", значение))`.
4. В тестах: `findById`/`findOne`/`findAll`, ожидание — `await(() -> repo.findBy…(…), Described.of(…), timeout)`,
   изменение — `update(id, Map.of("атрибут", значение))`. Тест переводится целиком.
5. Метод DBHelper без вызовов удаляется в том же PR; обновить docs/db-migration-status.md.
