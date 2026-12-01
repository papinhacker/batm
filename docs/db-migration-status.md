# Статус перехода проверок БД на entity

Дизайн: docs/db-design.md. Таблица обновляется в каждом PR, который переводит тесты или удаляет методы DBHelper.

Состояние на 30.11.2026: каркас `ru.vtb.core.db` готов (docs/db-howto.md), entity реальных таблиц нет,
тесты не переведены.

| БД (`Database`) | Есть entity | Тесты переведены | Осталось методов DBHelper (из них с вызовами) | Мест вызова: проверки в тестах / подготовка данных |
|---|---|---|---|---|
| SOLAR | нет | 0 | 11 (4) | 5 / 0 |
| SOLAR_ACC | нет | 0 | 5 (3) | 3 / 0 |
| BATM_DEVICES | нет | 0 | 8 (8) | 25 / 7 |
| BATM_CLEARING | нет | 0 | 10 (9) | 10 / 6 |
| BATM_ZOD | нет | 0 | 1 (1) | 2 / 0 |
| BATM_BIN | нет | 0 | 2 (2) | 2 / 0 |
| BATM_OUTBOX | нет | 0 | 7 (4) | 10 / 0 |
| BATM_ACC_ROUTE_S3 | нет | 0 | 3 (3) | 6 / 1 |
| BATM_ACC_ROUTE_PP | нет | — | 0 | — |
| BATM_ACC | нет | 0 | 3 (3) | 7 / 0 |
| BATM_TRANSACTIONS_AGR | нет | 0 | 15 (15) | 7 / 16 |
| BATM_TRANSACTIONS_AGR_SRV | нет | 0 | 8 (8) | 7 / 3 |
| BATM_OPERATIONS_SIOR | нет | 0 | 5 (5) | 5 / 2 |
| BATM_SIOR_PRODUCT_ACC | нет | — | 0 | — |

Всего 76 public-методов DBHelper, 13 из них без вызовов.

- **Два метода на две БД.** `TransAgr.getTerminalIdsToAggregator` и `TransAgr.getTerminalIdsToGenerator`
  читают BATM_TRANSACTIONS_AGR и BATM_CLEARING, поэтому учтены в обеих строках.
- **`Devices.getRandomFullAbsBranchCode`** сам SQL не выполняет: вызывает `getAbsBranchCodes`. Учтён в BATM_DEVICES.
- **Проверки в тестах** — вызовы из классов `*Tests`, `SolarEndToEnds`.
- **Подготовка данных** — генераторы сообщений, `TransactionDto`, `SemiTransaction`, `CommonModelHelper`,
  `SaveAgreementGenerator`, `PrepareEnvironmentTool`.

## Методы без вызовов (кандидаты на удаление — вопрос 9 в docs/db-design.md)

| БД | Метод |
|---|---|
| SOLAR | `getServiceProviderDataByAgreementNumber` |
| SOLAR | `getTransactionDataByRRN(String)` |
| SOLAR | `getTransactionDataByRRN(String, String, long...)` |
| SOLAR | `getClassifierDataByAgreementNumber` |
| SOLAR | `getAgreementDataWithLinkedDevices` |
| SOLAR | `getAgreementDataByAccessorNumber` |
| SOLAR | `getAgreementIdByAgreementNumber` |
| SOLAR_ACC | `getDebitOrCreditAccountsNumber` |
| SOLAR_ACC | `getTransactionShowcaseDataByAggregationKey` |
| BATM_CLEARING | `Clearing.getTimeStartInManagementZod` |
| BATM_OUTBOX | `BatmDP.getOperationDetails` |
| BATM_OUTBOX | `BatmDP.getOutboxMessagesData` |
| BATM_OUTBOX | `BatmDP.getOutboxMessagesSentData` |

## Как пересчитать

Вызовы ищутся по квалифицированному имени (вложенный класс DBHelper + метод; у методов верхнего уровня — `DBHelper.`),
статических импортов DBHelper в проекте нет:

```bash
grep -rnE '\b(DBHelper|Devices|Clearing|BatmBin|BatmDP|BatmAccRouteS3|BatmAcc|Zod|TransAgr|TransAgrSrv|OperSior)\.[a-zA-Z0-9]+\(' src --include=*.java | grep -v 'utils/DBHelper.java'
```

Перевод БД считается законченным, когда тесты этой БД переведены и у неё в таблице 0 методов DBHelper
(не считая методов, которые держат только архивные тесты).
