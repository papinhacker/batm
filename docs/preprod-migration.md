# Обновление preprod.properties: Kafka-ключи основного кластера

Новые ключи основного кластера Kafka — с префиксом `kafka.batm.` (docs/kafka-design.md, раздел 1.3).
До обновления файла прогон на preprod работает со старыми ключами, но в логе при старте есть предупреждения:

```
[WARNING] ... Устаревший ключ 'bootstrap.servers' в properties: переименуйте его в 'kafka.batm.bootstrap.servers' (docs/preprod-migration.md)
```

Значения **не меняются**: переименовываются только ключи (пароли остаются зашифрованными тем же `-Dekey`).

## Что переименовать

| Было | Стало |
|---|---|
| `bootstrap.servers` | `kafka.batm.bootstrap.servers` |
| `ssl.truststore.type` | `kafka.batm.ssl.truststore.type` |
| `ssl.truststore.password` | `kafka.batm.ssl.truststore.password` |
| `ssl.keystore.type` | `kafka.batm.ssl.keystore.type` |
| `ssl.keystore.password` | `kafka.batm.ssl.keystore.password` |

Ключи `kafka.uasp.*`, `kafka.ods.*` и все остальные не трогаются.

## Шаги на контуре

Файл лежит рядом с fat-jar: `src/main/resources/properties/preprod.properties`. Команды выполняются из каталога,
где лежит jar.

1. Резервная копия:

```bash
cp src/main/resources/properties/preprod.properties src/main/resources/properties/preprod.properties.bak
```

2. Переименование ключей (только 5 строк из таблицы; строки, где ключ уже с префиксом, не меняются):

```bash
sed -i -E 's/^(bootstrap\.servers|ssl\.(truststore|keystore)\.(type|password))=/kafka.batm.\1=/' src/main/resources/properties/preprod.properties
```

3. Проверка — должно быть ровно 5 строк, все начинаются с `kafka.batm.`:

```bash
grep -nE '^(kafka\.batm\.)?(bootstrap\.servers|ssl\.(truststore|keystore)\.(type|password))=' src/main/resources/properties/preprod.properties
```

4. Проверка, что значения не изменились (вывод должен быть пустым):

```bash
diff <(sed -E 's/^kafka\.batm\.//' src/main/resources/properties/preprod.properties) src/main/resources/properties/preprod.properties.bak
```

5. Первый прогон после обновления: в логе нет предупреждений «Устаревший ключ», есть строка
   `Kafka-кластер 'batm': читаем N партиций топиков [...] с конца`.

## Если что-то пошло не так

- **Ошибка «Заданы оба ключа 'kafka.batm.X' и устаревший 'X' с разными значениями»** — в файле остались обе строки
  с разными значениями. Удалите строку со старым ключом `X` (значение в `kafka.batm.X` должно быть правильным).
- **Прогон падает при старте с «Kafka-кластер 'batm': ...»** — это не связано с переименованием (позиции не
  зафиксированы, топик не существует, ошибка подключения/SSL). Текст ошибки называет топик или этап.
- **Откат**:

```bash
mv src/main/resources/properties/preprod.properties.bak src/main/resources/properties/preprod.properties
```

Старые ключи поддерживаются до следующего релиза (после него — только `kafka.batm.*`).

## Необязательные новые ключи (значения по умолчанию подходят, добавлять не нужно)

| Ключ | По умолчанию | Назначение |
|---|---|---|
| `kafka.<имя>.ssl.truststore.location` / `.keystore.location` | `kafka/<cenv>-batm-*.p12` | своё хранилище для кластера (путь от `src/main/resources`) |
| `kafka.<имя>.topic.prefix` | пусто | префикс имён топиков кластера на контуре |
| `kafka.startup.timeout` | `PT60S` | ожидание фиксации позиций при старте |
| `kafka.store.max.messages.per.topic` | `50000` | лимит сообщений в памяти на топик |
| `kafka.store.ttl` | `PT60M` | время жизни сообщения в памяти |
| `kafka.partitions.refresh` | `PT30S` | как часто искать новые партиции |

---

# Перешифровка секретов в ENC2 (AES-256-GCM)

Пароли и ключи доступа по-прежнему хранятся в properties в зашифрованном виде: так их можно использовать
при локальном запуске. Изменились формат шифрования и правила чтения.

## Откуда берётся секрет (по приоритету)

| # | Источник | Когда используется |
|---|---|---|
| 1 | Переменная окружения `AT_<КЛЮЧ>` | Если задана и непустая. Имя: `AT_` + ключ в верхнем регистре, все символы, кроме букв и цифр, заменяются на `_`. Например, `db.batm.bin.password` → `AT_DB_BATM_BIN_PASSWORD`, `db.batm.sior,product.acc.password` → `AT_DB_BATM_SIOR_PRODUCT_ACC_PASSWORD`. Работает, даже если ключа нет в properties, и не требует `-Dekey`. Удобно для отладки и для CI с секретными переменными. В лог попадает только имя переменной |
| 2 | Значение с префиксом `ENC2:` | AES-256-GCM; ключ AES получается через PBKDF2-HMAC-SHA256 из `-Dekey` (600 000 итераций). Соль и IV случайные для каждого значения |
| 3 | Значение без префикса | Старый DES, расшифровывается как раньше, но с предупреждением в логе `Секрет '<ключ>' зашифрован в старом формате DES — перешифруйте…`. Поддерживается, пока файл не перешифрован |

- **Ошибка** (неверный `-Dekey`, повреждённое значение, зашифрованное значение без `-Dekey`) — исключение с именем
  ключа. Раньше вместо исключения возвращался null или само зашифрованное значение. Ни значение, ни шифротекст,
  ни `-Dekey` в логи и тексты ошибок не попадают.
- **Новые значения** шифруются так: `java -Dekey=<ключ> -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.SecretTool
  encrypt <строка>` → `ENC2:…`.

## Шаги на preprod-контуре

1. Соберите fat-jar из текущей ветки (`mvn -q package -DskipTests`) или возьмите его из сборки CI.
2. Перешифруйте файл. Ключ тот же, что `-Dekey` прогонов preprod:
   ```bash
   java -Dekey=<ключ> -cp auto-testing-1.0-fat-tests.jar ru.vtb.tools.SecretTool migrate src/main/resources/properties/preprod.properties
   ```
   - Рядом появится `preprod.properties.migrated`; исходный файл не меняется.
   - Перешифровываются значения ключей, в имени которых есть `password`, `secret` или `access.key` (без учёта
     регистра) и которые ещё не `ENC2:`. Каждое значение расшифровывается DES, шифруется в ENC2 и проверяется
     обратной расшифровкой. Перед записью оба файла сверяются целиком.
   - Комментарии, порядок строк, пробелы и переводы строк сохраняются, меняются только значения секретов.
   - В stdout печатаются только имена ключей: «Перешифровано в ENC2», «Уже в ENC2» и, если есть,
     «Похоже на DES, но имя ключа не похоже на секрет — не тронуто, проверьте». Ключи из последнего списка
     перешифруйте вручную командой `encrypt` (сначала `decrypt`, затем `encrypt`) или сообщите разработчикам.
   - Если хоть одно значение не расшифровалось (неверный ключ), файл не создаётся, а ошибка перечисляет ключи.
     Если `.migrated` уже существует, команда тоже ничего не делает: удалите его и запустите снова.
3. Сравните файлы: должны отличаться только строки секретов, и только значением после `=`:
   ```bash
   diff src/main/resources/properties/preprod.properties src/main/resources/properties/preprod.properties.migrated
   ```
4. Замените файл, оставив резервную копию:
   ```bash
   cp src/main/resources/properties/preprod.properties src/main/resources/properties/preprod.properties.des.bak
   mv src/main/resources/properties/preprod.properties.migrated src/main/resources/properties/preprod.properties
   ```
5. Запустите любой сьют с БД и S3 (например, BatmClearing) с обычными `-Dcenv=preprod -Dekey=…`. В логе не должно
   быть предупреждений `зашифрован в старом формате DES`. Ошибка `Секрет '<ключ>' (ENC2) не расшифрован`
   означает, что `-Dekey` прогона отличается от ключа, которым запускали `migrate`.

## Если что-то пошло не так

Верните резервную копию: старый DES читается и дальше, с предупреждением.
```bash
mv src/main/resources/properties/preprod.properties.des.bak src/main/resources/properties/preprod.properties
```

Временно обойти проблемный секрет можно переменной окружения `AT_<КЛЮЧ>` на агенте CI: она приоритетнее
значения в файле.

`test.properties` в репозитории перешифровывается так же (`migrate src/main/resources/properties/test.properties`);
результат коммитится вместо исходного файла.
