package ru.vtb.core.utils;

import ru.vtb.core.utils.sql.Database;
import ru.vtb.core.utils.sql.SQLHelper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static ru.vtb.core.common.EnvConstants.TIMEOUT;

public class DBHelper {

    public static final SQLHelper solar = new SQLHelper(Database.SOLAR);
    public static final SQLHelper solarAcc = new SQLHelper(Database.SOLAR_ACC);
    public static final SQLHelper batmDevices = new SQLHelper(Database.BATM_DEVICES);
    public static final SQLHelper batmClearing = new SQLHelper(Database.BATM_CLEARING);
    public static final SQLHelper batmZod = new SQLHelper(Database.BATM_ZOD);
    public static final SQLHelper batmBin = new SQLHelper(Database.BATM_BIN);
    public static final SQLHelper batmOutbox = new SQLHelper(Database.BATM_OUTBOX);
    public static final SQLHelper batmAccRouteS3 = new SQLHelper(Database.BATM_ACC_ROUTE_S3);
    public static final SQLHelper batmAccRoutePP = new SQLHelper(Database.BATM_ACC_ROUTE_PP);
    public static final SQLHelper batmAcc = new SQLHelper(Database.BATM_ACC);
    public static final SQLHelper batmTransAgr = new SQLHelper(Database.BATM_TRANSACTIONS_AGR);
    public static final SQLHelper batmTransAgrSrv = new SQLHelper(Database.BATM_TRANSACTIONS_AGR_SRV);
    public static final SQLHelper batmOperSior = new SQLHelper(Database.BATM_OPERATIONS_SIOR);
    public static final SQLHelper batmProductSior = new SQLHelper(Database.BATM_SIOR_PRODUCT_ACC);

    private DBHelper() {
    }

    /**
     * @param agreementNumber
     * @return
     */
    public static List<Map<String, Object>> getServiceProviderDataByAgreementNumber(String agreementNumber) {
        String query = """
                select
                bfi.code as fin_code,
                bp.code as product_code,
                bat.code as acsr_type_code,
                cct.code as client_type_code,
                cc.cl_number as client_number,
                ba.fin_institution_id as fin_institution_id,
                ba.currency as currency,
                ba.signature_date as signature_date,
                ba.effective_date as effective_date,
                ba.banking_date as banking_date,
                ba.audit_date as audit_date,
                bb.code as branch_code,
                ba2."attributes"::json ->> 'TERMINAL_TYPE' as accessor_type
                from bo_agreement ba
                inner join bo_fin_institution bfi on ba.fin_institution_id = bfi.id
                inner join bo_product bp on ba.product_id = bp.id
                inner join bo_accessor ba2 on ba.id = ba2.agreement_id
                inner join bo_accessor_type bat on bat.id = ba2.accessor_type_id
                inner join crm_client cc on ba.client_id = cc.id
                inner join crm_client_type cct on cc.type_id = cct.id
                inner join bo_branch bb on bb.id = ba.branch_id
                where agr_number = ?
                """;
        return solar.query(query, agreementNumber);
    }

    /**
     * Данные по транзакции через RRN
     *
     * @param rrn
     * @return
     */
    public static Map<String, Object> getTransactionDataByRRN(String rrn) {
        String query = """
                select *
                from bo_txn
                where ret_ref_number = ?
                ORDER BY txn_date
                LIMIT 1
                """;
        return first(solar, solar.awaitRows(query, Duration.ofSeconds(TIMEOUT), rrn), "ret_ref_number=" + rrn);
    }

    public static Map<String, Object> getTransactionDataByRRN(String rrn, String txnDirection, long... timeout) {
        String query = """
                select *
                from bo_txn
                where ret_ref_number = ?
                and txn_direction = ?
                ORDER BY txn_date
                LIMIT 1
                """;
        return first(solar, solar.awaitRows(query, Duration.ofSeconds(timeout.length > 0 ? timeout[0] : TIMEOUT), rrn, txnDirection), "ret_ref_number=" + rrn + ", txn_direction=" + txnDirection);
    }

    /**
     * Возвращает данные по старому договору
     *
     * @param agreementNumber - номер договора
     * @return
     */
    public static Map<String, Object> getClassifierDataByAgreementNumber(String agreementNumber, long timeoutIsSecs) {
        String query = """
                select cdet.code as type,
                ba.agr_number,
                cct.code as status_type,
                ccv.code as state,
                cc.*
                from cls_classifier cc
                inner join cls_domain_entity_type cdet on cdet.id = cc.domain_entity_type_id
                inner join cls_classifier_type cct on cct.id = cc.classifier_type_id
                inner join cls_classifier_value ccv on ccv.id = cc.classifier_value_id
                inner join bo_agreement ba on ba.id = cc.domain_entity_id
                where ba.agr_number = ?
                """;
        return first(solar, solar.awaitRows(query, Duration.ofSeconds(timeoutIsSecs), agreementNumber), "ba.agr_number=" + agreementNumber);
    }

    public static Map<String, Object> getClassifierDataByAgreementId(String agreementId) {
        String query = """
                select *
                from cls_classifier cc
                inner join cls_classifier_type cct on cc.classifier_type_id = cct.id
                inner join cls_classifier_value ccv on cc.classifier_value_id = ccv.id
                where ccv.code = 'TO_CLOSING'
                and cct.code = 'AGREEMENT_STATUS'
                and domain_entity_id = ?
                """;
        return first(solar, solar.query(query, agreementId), "domain_entity_id=" + agreementId);
    }

    /**
     * Возвращает данные о договоре
     *
     * @return
     */
    public static Map<String, Object> getAgreementDataByAgreementId(String agreementId) {
        String query = """
                select *
                from bo_agreement
                where id = ?
                """;
        return first(solar, solar.query(query, agreementId), "id=" + agreementId);
    }

    /**
     * Возвращает данные о связи договора и УС
     *
     * @return
     */
    public static Map<String, Object> getAgreementAndTerminalRelationshipDataByAgreementId(String agreementId) {
        String query = """
                select *
                from bo_accessor
                where agreement_id = ?
                """;
        return first(solar, solar.query(query, agreementId), "agreement_id=" + agreementId);
    }

    /**
     * Возвращает данные о договоре и связанных с ним устройствах
     *
     * @param agreementNumber
     * @return
     */
    public static Map<String, Object> getAgreementDataWithLinkedDevices(String agreementNumber) {
        String query = """
                select ba.state, ba.access_number, ba2.client_id, ba2.*
                from bo_accessor ba
                inner join bo_agreement ba2 on ba2.id = ba.agreement_id
                where ba2.agr_number = ?
                """;
        return first(solar, solar.query(query, agreementNumber), "ba2.agr_number=" + agreementNumber);
    }

    /**
     * Возвращает данные о договоре через номер устройства
     *
     * @param accessorNumber
     * @return
     */
    public static List<Map<String, Object>> getAgreementDataByAccessorNumber(String accessorNumber, long timeoutInSecs) {
        String query = """
                select
                bfi.code as fin_code,
                bp.code as product_code,
                bat.code as acsr_type_code,
                cct.code as client_type_code,
                cc.cl_number as client_number,
                ba.fin_institution_id as fin_institution_id,
                ba.currency as currency,
                ba.id,
                ba.signature_date as signature_date,
                ba.effective_date as effective_date,
                ba.banking_date as banking_date,
                ba.audit_date as audit_date,
                bb.code as branch_code,
                ba2."attributes"::json ->> 'TERMINAL_TYPE' as accessor_type
                from bo_agreement ba
                inner join bo_fin_institution bfi on ba.fin_institution_id = bfi.id
                inner join bo_product bp on ba.product_id = bp.id
                inner join bo_accessor ba2 on ba.id = ba2.agreement_id
                inner join bo_accessor_type bat on bat.id = ba2.accessor_type_id
                inner join crm_client cc on ba.client_id = cc.id
                inner join crm_client_type cct on cc.type_id = cct.id
                inner join bo_branch bb on bb.id = ba.branch_id
                where ba2.access_number = ?
                and (state isnull or state = 'I')
                """;
        return solar.awaitRows(query, Duration.ofSeconds(timeoutInSecs), accessorNumber);
    }

    public static String getProcessedBinFileMetadataByBinFilename(String filename) {
        String query = """
                select status
                from bch_file_job bfj
                where file_name = ?
                """;
        return solar.awaitFirstField(query, Duration.ofSeconds(TIMEOUT), filename);
    }

    public static String getAgreementIdByAgreementNumber(String agreementNumber) {
        String query = """
                select id
                from bo_agreement ba
                where agr_number = ?
                """;
        return solar.queryFirstField(query, agreementNumber);
    }

    /**
     * Возвращает данные о связи договора и счета
     *
     * @return
     */
    public static List<Map<String, Object>> getAgreementAndAccountRelationshipDataByAgreementId(String agreementId) {
        String query = """
                select *
                from acc_account
                where agreement_id = ?
                """;
        return solarAcc.query(query, agreementId);
    }

    public static String getDebitOrCreditAccountsNumber(String agreementId) {
        String query = """
                select account_number
                from acc_account
                where agreement_id = ?
                and status = 'A'
                and account_number like '20208810%'
                """;
        return solarAcc.queryFirstField(query, agreementId);
    }

    /**
     * Возвращает данные о связи договора и счета
     *
     * @return
     */
    public static Map<String, Object> getAgreementAndAccountRelationshipDataByAccountNumber(String accountNumber) {
        String query = """
                select *
                from acc_account
                where account_number = ?
                """;
        return first(solarAcc, solarAcc.query(query, accountNumber), "account_number=" + accountNumber);
    }

    /**
     * Возвращает данные о связи договора и счета
     *
     * @return
     */
    public static Map<String, Object> getAgreementAndAccountRelationshipDataByAccountNumberAndAgreementId(String accountNumber, String agreementId) {
        String query = """
                select *
                from acc_account
                where account_number = ?
                and agreement_id = ?
                """;
        return first(solarAcc, solarAcc.query(query, accountNumber, agreementId), "account_number=" + accountNumber + ", agreement_id=" + agreementId);
    }

    public static List<Map<String, Object>> getTransactionShowcaseDataByAggregationKey(String aggregationKey, long... timeout) {
        String query = """
                select paefa.aggregation_key, paefa.txn_direction, paefa.account_number, paefa. export_status, paefa.gl_code
                from prj_acc_entry_for_aggreg paefa
                where paefa.aggregation_key = ?
                """;
        return solarAcc.awaitRows(query, Duration.ofSeconds(timeout.length > 0 ? timeout[0] : TIMEOUT), aggregationKey);
    }

    /**
     * @return первая строка результата
     * @throws AssertionError "В &lt;БД&gt; не найдено строк по &lt;ключ&gt;", если строк нет
     */
    private static <T> T first(SQLHelper db, List<T> rows, String key) {
        if (rows.isEmpty()) {
            throw new AssertionError("В %s не найдено строк по %s".formatted(db.getDbName(), key));
        }
        return rows.get(0);
    }

    private static List<String> getFirstColumnResults(List<Map<String, Object>> table) {
        List<String> result = new ArrayList<>();
        table.forEach(s -> result.add(s.values().stream().map(Object::toString).toList().get(0)));
        return result;
    }

    public static class Devices {
        private Devices() {
        }

        public static List<Map<String, Object>> getDeviceDataByDeviceId(String deviceId, long... timeoutInSecs) {
            String query = """
                    select *
                    from devices
                    where ATM_id = ?
                    """;
            return batmDevices.awaitRows(query, Duration.ofSeconds(timeoutInSecs.length > 0 ? timeoutInSecs[0] : TIMEOUT), deviceId);
        }

        public static Map<String, Object> getDeviceHistoryDataByDeviceID(String deviceId) {
            String query = """
                    select *
                    from devices_history_action
                    where atm_id = ?
                    """;
            return first(batmDevices, batmDevices.awaitRows(query, Duration.ofSeconds(TIMEOUT), deviceId), "atm_id=" + deviceId);
        }

        public static List<String> getAbsBaseBranchCodeReference(boolean is511) {
            String query = """
                    select abs_base_branch
                    from branch_match bm
                    where abs_branch_main %s= '00000'
                    """;
            return getFirstColumnResults(batmDevices.awaitRows(query.formatted(is511 ? "" : "!"), Duration.ofSeconds(TIMEOUT)));
        }

        public static String getAbsBranchMainByAbsBaseBranch(String absBaseBranch) {
            String query = """
                    select abs_branch_main
                    from branch_match
                    where abs_base_branch = ?
                    """;
            return batmDevices.queryFirstField(query, absBaseBranch);
        }

        public static List<String> getAbsBranchCodes() {
            String query = """
                    select abs_branch_main
                    from branch_match bm
                    """;
            return getFirstColumnResults(batmDevices.awaitRows(query, Duration.ofSeconds(TIMEOUT)));
        }

        public static String getRandomFullAbsBranchCode(String... excludeOf) {
            List<String> branchCodes = Devices.getAbsBranchCodes();
            if (excludeOf.length > 0)
                branchCodes.remove(excludeOf[0]);
            return branchCodes.get(ThreadLocalRandom.current().nextInt(branchCodes.size()));
        }

        public static Map<String, Object> getDeviceAccountsDataByDeviceID(String deviceId) {
            String query = """
                    select *
                    from devices_accounts da
                    where ATM_ID = ?
                    """;
            return first(batmDevices, batmDevices.awaitRows(query, Duration.ofSeconds(TIMEOUT), deviceId), "ATM_ID=" + deviceId);
        }

        public static void setIsInAccStatus(String deviceId, boolean status) {
            String query = """
                    update devices_accounts
                    set is_in_acc = ?
                    where ATM_ID = ?
                    """;
            batmDevices.executeUpdate(query, status ? "T" : "F", deviceId);
        }
    }

    public static class Clearing {
        private Clearing() {
        }

        public static Map<String, Object> getDeviceDataByID(String deviceId) {
            String query = """
                    select *
                    from device
                    where atm_id = ?
                    """;
            return first(batmClearing, batmClearing.awaitRows(query, Duration.ofSeconds(TIMEOUT), deviceId), "atm_id=" + deviceId);
        }

        public static List<String> getCorpToJsonDevicesIds(Boolean... atmMigration) {
            String query = """
                    select atm_id
                    from device
                    where corp_to_json = 'Y'
                    %s
                    """;
            return getFirstColumnResults(batmClearing.queryQuiet(query.formatted(determineAtmMigration(atmMigration))));
        }

        public static List<String> getFlToJsonDevicesIds(Boolean... atmMigration) {
            String query = """
                    select atm_id
                    from device
                    where fl_to_json = 'Y'
                    and location_type = 'Y'
                    %s
                    """;
            return getFirstColumnResults(batmClearing.queryQuiet(query.formatted(determineAtmMigration(atmMigration))));
        }

        private static String determineAtmMigration(Boolean... atmMigration) {
            Boolean buff = atmMigration.length == 0 ? null : atmMigration[0];
            if (buff != null)
                return "and atm_migration = '%s'".formatted(buff ? "T" : "F");
            else return "";
        }

        /**
         * Возвращает дату последней обработки шестого рейса клиринга
         * (направление сообщение в sutp-events о завершении банковского дня)
         */
        public static String getSendingMessageZodDate() {
            String query = """
                    select sending_message_zod
                    from zod_management zm
                    """;
            return batmClearing.queryFirstField(query);
        }

        /**
         * Возвращает время ежедневной отправки сообщения в СУТП о закрытии банковского дня
         * (при отсутствии полного набора шесторого рейса клиринга в этот день)
         */
        public static String getTimeStartInManagementZod() {
            String query = """
                    select time_start
                    from zod_management zm
                    """;
            return batmClearing.queryFirstField(query);
        }

        /**
         * @return строка zod_management (sending_message_zod, time_start) как есть, NULL сохраняется — для восстановления
         */
        public static Map<String, Object> getZodManagement() {
            String query = """
                    select sending_message_zod, time_start
                    from zod_management zm
                    """;
            return first(batmClearing, batmClearing.query(query), "zod_management");
        }

        /**
         * Восстанавливает zod_management значениями из {@link #getZodManagement()} (null — NULL в колонке).
         */
        public static void restoreZodManagement(Object sendingMessageZod, Object timeStart) {
            List<Object> params = new ArrayList<>();
            String sendingSql = sendingMessageZod == null ? "null" : "?";
            if (sendingMessageZod != null) {
                params.add(String.valueOf(sendingMessageZod));
            }
            String timeStartSql = timeStart == null ? "null" : "?";
            if (timeStart != null) {
                params.add(String.valueOf(timeStart));
            }
            String query = """
                    update zod_management
                    set sending_message_zod = %s, time_start = %s
                    """.formatted(sendingSql, timeStartSql);
            batmClearing.executeUpdate(query, params.toArray());
        }

        public static Map<String, Object> getDataOfClearingTransactions(String authCode, String rrn) {
            String query = """
                    select *
                    from clearing_data cd
                    where auth_code = ?
                    and rrn = ?
                    """;
            return first(batmClearing, batmClearing.query(query, authCode, rrn), "auth_code=" + authCode + ", rrn=" + rrn);
        }

        /**
         * Обновляет дату последней обработки шестого рейса клиринга (направление сообщение в sutp-events о завершении банковского дня)
         *
         * @param date
         */
        public static void updateSendingMessageZodDate(String date) {
            String query = """
                    update zod_management
                    set sending_message_zod = ?
                    """;
            batmClearing.executeUpdate(query, date);
        }

        /**
         * Обновляет время ежедневной отправки сообщения в СУТП о закрытии банковского дня
         * (при отсутствии полного набора шесторого рейса клиринга в этот день)
         *
         * @param time
         */
        public static void updateTimeStartInManagementZod(String time) {
            String query = """
                    update zod_management
                    set time_start = ?
                    """;
            batmClearing.executeUpdate(query, time);
        }
    }

    public static class BatmBin {
        private BatmBin() {
        }

        public static String getBinFileProcessingStatusByFilename(String filename) {
            String query = """
                    select status
                    from bin_file
                    where "name" = ?
                    """;
            return batmBin.awaitFirstField(query, Duration.ofSeconds(TIMEOUT), filename);
        }

        public static String getDateOfDeletedFileFromS3ByFilename(String filename) {
            String query = """
                    select date_batm_output_bin_batm_way_in
                    from bin_file_deleted_s3 bfds
                    where batm_output_bin_batm_way_in = ?
                    """;
            return batmBin.awaitFirstField(query, Duration.ofSeconds(TIMEOUT), filename);
        }
    }

    public static class BatmDP {
        private BatmDP() {
        }

        public static Map<String, Object> getOperationDetails(String accountDocumentId) {
            String query = """
                    select *
                    from operation_details
                    where object_id = ?
                    """;
            return first(batmOutbox, batmOutbox.query(query, accountDocumentId), "object_id=" + accountDocumentId);
        }

        public static List<Map<String, Object>> getOutboxMessagesData(String instructionId, String transactionId) {
            String query = """
                    select *
                    from batm_outbox.msg_content_0
                    where "content"::text like ?
                    or "content"::text like ?
                    union all
                    select *
                    from batm_outbox.msg_content_1
                    where "content"::text like ?
                    or "content"::text like ?
                    """;
            return batmOutbox.awaitRows(query, Duration.ofSeconds(TIMEOUT),
                    "%" + instructionId + "%", "%" + transactionId + "%", "%" + instructionId + "%", "%" + transactionId + "%");
        }

        public static List<String> getOutboxMessagesSentData(List<String> messageIds) {
            String query = """
                    select kafka_partition
                    from msg_sent
                    where message_id = ANY(?)
                    """;
            return getFirstColumnResults(batmOutbox.query(query, messageIds));
        }

        /**
         * Запись об инструкции без ожидания (для поллинга)
         *
         * @param instructionId - id инструкции
         */
        public static List<Map<String, Object>> getInstructionRows(String instructionId) {
            String query = """
                    select *
                    from batm_outbox.instruction
                    where instruction_id = ?
                    """;
            return batmOutbox.queryQuiet(query, instructionId);
        }

        /**
         * Запись о транзакции без ожидания (для поллинга)
         *
         * @param transactionId - id транзакции
         */
        public static List<Map<String, Object>> getTransactionRows(String transactionId) {
            String query = """
                    select *
                    from batm_outbox.transaction
                    where id = ?
                    """;
            return batmOutbox.queryQuiet(query, transactionId);
        }

        /**
         * message_id записей из msg_content_0 и msg_content_1 по ключу
         *
         * @param key - id инструкции или транзакции
         */
        public static List<String> getOutboxMessageIdsByKey(String key) {
            String query = """
                    select message_id
                    from batm_outbox.msg_content_0
                    where key = ?
                    union all
                    select message_id
                    from batm_outbox.msg_content_1
                    where key = ?
                    """;
            return getFirstColumnResults(batmOutbox.awaitRows(query, Duration.ofSeconds(TIMEOUT), key, key));
        }

        public static List<Map<String, Object>> getOutboxMessagesSent(List<String> messageIds) {
            String query = """
                    select *
                    from msg_sent
                    where message_id = ANY(?)
                    """;
            return batmOutbox.awaitRows(query, Duration.ofSeconds(TIMEOUT), messageIds);
        }
    }

    public static class BatmAccRouteS3 {
        private BatmAccRouteS3() {
        }

        public static Map<String, Object> getAccRouteS3TransactionFileDataByMessageId(String messageId) {
            String query = """
                    select *
                    from transaction_files
                    where message_id = ?
                    """;
            return first(batmAccRouteS3, batmAccRouteS3.awaitRows(query, Duration.ofSeconds(TIMEOUT), messageId), "message_id=" + messageId);
        }

        public static List<Map<String, Object>> getAccRouteS3TransactionsDataByTransactionFileId(String transactionFileId) {
            String query = """
                    select *
                    from transactions
                    where transaction_file_id = ?
                    """;
            return batmAccRouteS3.awaitRows(query, Duration.ofSeconds(480L), transactionFileId);
        }

        /**
         * @return записи transactions файла на момент вызова (без ожидания)
         */
        public static List<Map<String, Object>> findAccRouteS3TransactionsByTransactionFileId(String transactionFileId) {
            String query = """
                    select *
                    from transactions
                    where transaction_file_id = ?
                    """;
            return batmAccRouteS3.query(query, transactionFileId);
        }

        /**
         * @return записи transactions, размеченные именем файла, на момент вызова (без ожидания)
         */
        public static List<Map<String, Object>> findAccRouteS3TransactionsByFileName(String fileName) {
            String query = """
                    select *
                    from transactions
                    where file_name = ?
                    """;
            return batmAccRouteS3.query(query, fileName);
        }

        /**
         * Ждёт, пока запись transaction_files сообщения получит статус (робот разбора запускается раз в 5 минут).
         */
        public static Map<String, Object> awaitAccRouteS3TransactionFileStatus(String messageId, String status) {
            String query = """
                    select *
                    from transaction_files
                    where message_id = ? and status = ?
                    """;
            return first(batmAccRouteS3, batmAccRouteS3.awaitRows(query, Duration.ofSeconds(480L), messageId, status),
                    "message_id=" + messageId + ", status=" + status);
        }

        /**
         * @return случайный филиал (branch_match), по которому в transactions нет ещё не выгруженных записей
         * (actual = true, file_name is null) потока streamType за дату operationDate — в файл попадут только записи теста
         */
        public static String getRandomBranchWithoutUnsentTransactions(int streamType, String operationDate) {
            String query = """
                    select distinct branch_code
                    from transactions
                    where actual = true and file_name is null and stream_type = ? and operation_date = cast(? as date)
                    """;
            List<String> busy = getFirstColumnResults(batmAccRouteS3.query(query, streamType, operationDate));
            List<String> free = new ArrayList<>(Devices.getAbsBranchCodes());
            free.removeAll(busy);
            if (free.isEmpty()) {
                throw new IllegalStateException("Нет филиала без невыгруженных записей transactions (поток %d, дата %s)"
                        .formatted(streamType, operationDate));
            }
            return free.get(ThreadLocalRandom.current().nextInt(free.size()));
        }

        /**
         * @return пары (branch_code, stream_type) с невыгруженными записями (actual = true, file_name is null) за дату
         */
        public static List<Map<String, Object>> findUnsentBranchStreams(String operationDate) {
            String query = """
                    select distinct branch_code, stream_type
                    from transactions
                    where actual = true and file_name is null and operation_date = cast(? as date)
                    """;
            return batmAccRouteS3.query(query, operationDate);
        }

        public static void truncateTransactions() {
            String query = """
                    truncate table transactions
                    """;
            batmAccRouteS3.executeUpdate(query);
        }
    }

    public static class BatmAcc {
        private BatmAcc() {
        }

        public static Map<String, Object> getAccountDataFromBatmAcc(String accNum, String atmId) {
            String query = """
                    select *
                    from active_accounts
                    where account_number = ? and atm_id = ?
                    """;
            return first(batmAcc, batmAcc.awaitRows(query, Duration.ofSeconds(TIMEOUT), accNum, atmId), "account_number=" + accNum + ", atm_id=" + atmId);
        }

        /**
         * @return все записи active_accounts устройства atmId на момент вызова (без ожидания)
         */
        public static List<Map<String, Object>> getAccountsDataFromBatmAcc(String atmId) {
            String query = """
                    select *
                    from active_accounts
                    where atm_id = ?
                    """;
            return batmAcc.query(query, atmId);
        }

        public static Map<String, Object> getAccountHistoryDataFromBatmAcc(String accNum, String atmId) {
            String query = """
                    select *
                    from history_accounts
                    where account_number = ? and atm_id = ?
                    """;
            return first(batmAcc, batmAcc.awaitRows(query, Duration.ofSeconds(TIMEOUT), accNum, atmId), "account_number=" + accNum + ", atm_id=" + atmId);
        }

        public static void decreaseHistoryAccountsStartTime(String atmId) {
            String query = """
                    update history_accounts
                    set date_start = '2020-01-01 10:10:10'
                    where atm_id = ?
                    """;
            batmAcc.executeUpdate(query, atmId);
        }
    }

    public static class Zod {
        private Zod() {
        }

        public static Map<String, Object> getSutpRequestData(String requestId) {
            String query = """
                    select *
                    from sutp_request
                    where request_id = ?
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(TIMEOUT), requestId), "request_id=" + requestId);
        }

        /**
         * Ждёт, пока событие СУТП получит статус.
         */
        public static Map<String, Object> awaitSutpRequestStatus(String requestId, String status, long timeoutInSecs) {
            String query = """
                    select *
                    from sutp_request
                    where request_id = ? and status = ?
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), requestId, status),
                    "request_id=" + requestId + ", status=" + status);
        }

        /**
         * Ждёт событие СУТП с именем eventName за операционный день operdayDate в статусе status.
         */
        public static Map<String, Object> awaitSutpRequest(String eventName, String operdayDate, String status, long timeoutInSecs) {
            String query = """
                    select *
                    from sutp_request
                    where event_name = ? and operday_date = cast(? as date) and status = ?
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), eventName, operdayDate, status),
                    "event_name=" + eventName + ", operday_date=" + operdayDate + ", status=" + status);
        }

        /**
         * @return события СУТП с именем eventName за операционный день на момент вызова (без ожидания)
         */
        public static List<Map<String, Object>> findSutpRequests(String eventName, String operdayDate) {
            String query = """
                    select *
                    from sutp_request
                    where event_name = ? and operday_date = cast(? as date)
                    """;
            return batmZod.query(query, eventName, operdayDate);
        }

        public static void setSutpRequestStatus(String requestId, String status) {
            String query = """
                    update sutp_request
                    set status = ?
                    where request_id = ?
                    """;
            batmZod.executeUpdate(query, status, requestId);
        }

        public static void deleteSutpRequest(String requestId) {
            String query = """
                    delete from sutp_request
                    where request_id = ?
                    """;
            batmZod.executeUpdate(query, requestId);
        }

        /**
         * Ждёт, пока у события СУТП появятся count связанных событий oper_day_close_event.
         */
        public static List<Map<String, Object>> awaitOperDayCloseEvents(String sutpRequestId, int count, long timeoutInSecs) {
            String countQuery = """
                    select *
                    from oper_day_close_event
                    where sutp_request_id = ?
                      and (select count(*) from oper_day_close_event where sutp_request_id = ?) >= ?
                    """;
            return batmZod.awaitRows(countQuery, Duration.ofSeconds(timeoutInSecs), sutpRequestId, sutpRequestId, count);
        }

        /**
         * @return message_id сообщения, отправленного batm_zod сервису systemSource по событию СУТП (ждёт запись)
         */
        public static String messageIdOf(String sutpRequestId, String systemSource, long timeoutInSecs) {
            String query = """
                    select *
                    from oper_day_close_event
                    where sutp_request_id = ? and system_source = ?
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), sutpRequestId, systemSource),
                    "sutp_request_id=" + sutpRequestId + ", system_source=" + systemSource)
                    .get("message_id").toString();
        }

        /**
         * @return связанное событие сервиса на момент вызова (без ожидания)
         */
        public static Map<String, Object> getOperDayCloseEvent(String sutpRequestId, String systemSource) {
            String query = """
                    select *
                    from oper_day_close_event
                    where sutp_request_id = ? and system_source = ?
                    """;
            return first(batmZod, batmZod.query(query, sutpRequestId, systemSource),
                    "sutp_request_id=" + sutpRequestId + ", system_source=" + systemSource);
        }

        /**
         * Ждёт, пока связанное событие сервиса получит ответ: status и recieved = true.
         */
        public static Map<String, Object> awaitOperDayCloseEventReceived(String sutpRequestId, String systemSource, String status,
                                                                          long timeoutInSecs) {
            String query = """
                    select *
                    from oper_day_close_event
                    where sutp_request_id = ? and system_source = ? and status = ? and recieved = true
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), sutpRequestId, systemSource, status),
                    "sutp_request_id=" + sutpRequestId + ", system_source=" + systemSource + ", status=" + status + ", recieved=true");
        }

        /**
         * Ждёт, пока у всех count связанных событий проставится sign_sutp = true.
         */
        public static List<Map<String, Object>> awaitOperDayCloseEventsSignedBySutp(String sutpRequestId, int count, long timeoutInSecs) {
            String query = """
                    select *
                    from oper_day_close_event
                    where sutp_request_id = ?
                      and (select count(*) from oper_day_close_event where sutp_request_id = ? and sign_sutp = true) >= ?
                    """;
            return batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), sutpRequestId, sutpRequestId, count);
        }

        /**
         * @return clearing_control на момент вызова (без ожидания)
         */
        public static List<Map<String, Object>> getClearingControl() {
            String query = """
                    select *
                    from clearing_control
                    """;
            return batmZod.query(query);
        }

        /**
         * Ждёт, пока у маски clearing_file проставится date_received = date.
         */
        public static Map<String, Object> awaitClearingReceived(String clearingFile, String date, long timeoutInSecs) {
            String query = """
                    select *
                    from clearing_control
                    where clearing_file = ? and date_received = cast(? as date)
                    """;
            return first(batmZod, batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs), clearingFile, date),
                    "clearing_file=" + clearingFile + ", date_received=" + date);
        }

        /**
         * Ждёт, пока date_received очистится у всех масок clearing_control.
         */
        public static List<Map<String, Object>> awaitClearingControlCleared(long timeoutInSecs) {
            String query = """
                    select *
                    from clearing_control
                    where not exists (select 1 from clearing_control where date_received is not null)
                    """;
            return batmZod.awaitRows(query, Duration.ofSeconds(timeoutInSecs));
        }

        /**
         * @param dateReceived дата (как её вернул {@link #getClearingControl()}) или null — очистить
         */
        public static void setClearingReceived(String clearingFile, Object dateReceived) {
            if (dateReceived == null) {
                batmZod.executeUpdate("""
                        update clearing_control
                        set date_received = null
                        where clearing_file = ?
                        """, clearingFile);
                return;
            }
            batmZod.executeUpdate("""
                    update clearing_control
                    set date_received = cast(? as date)
                    where clearing_file = ?
                    """, dateReceived.toString(), clearingFile);
        }
    }

    public static class TransAgr {

        private TransAgr() {
        }

        public static String getCurrentBankDate() {
            String query = """
                    select operday_date
                    from current_operday
                    """;
            return first(batmTransAgr, getFirstColumnResults(batmTransAgr.query(query)), "current_operday");
        }

        public static void setCurrentBankDate(String date) {
            String query = """
                        update current_operday
                        set operday_date = ?
                    """;
            batmTransAgr.executeUpdate(query, date);
        }

        public static List<Map<String, Object>> getTransactionsData(String messageId) {
            String query = """
                    select
                    trans_date,
                    trans_type,
                    bank_product_type,
                    arn,
                    name_file_clearing,
                    auth_code,
                    sic,
                    rrn,
                    trn,
                    card_number,
                    atm_id,
                    amount,
                    currency,
                    amount_fee,
                    atm_migration
                    from clearing_data
                    where message_id = ?
                    """;
            return batmTransAgr.awaitRows(query, Duration.ofSeconds(TIMEOUT), messageId);
        }

        public static Map<String, Object> getTransactionsMetaData(String messageId) {
            String query = """
                        select response_date_datamart, response_status_datamart
                        from clearing_data
                        where message_id = ?
                    """;
            return first(batmTransAgr, batmTransAgr.awaitRows(query, Duration.ofSeconds(TIMEOUT), messageId), "message_id=" + messageId);
        }

        public static Map<String, Object> getProductInstrIdAndTransId(String fileMask, String transType, String rrn) {
            String query = """
                        select product_instr_id, trans_id
                        from clearing_data
                        where name_file_clearing = ?
                        and trans_type = ?
                        and rrn = ?
                    """;
            return first(batmTransAgr, batmTransAgr.awaitRows(query, Duration.ofSeconds(TIMEOUT), fileMask, transType, rrn), "name_file_clearing=" + fileMask + ", trans_type=" + transType + ", rrn=" + rrn);
        }

        public static List<String> get20208AtmIds(List<String> originalAtmIds) {
            String query = """
                        select da.atm_id
                        from devices_acc da
                        left join pilot_accounting_devices pad2 on da.atm_id = pad2.atm_id
                        where da.atm_id = ANY(?)
                        and pad2.atm_id isnull
                        and account_number like '20208%'
                    """;
            return getFirstColumnResults(batmTransAgr.query(query, originalAtmIds));
        }

        public static String getNzrAccountNumber(String fileMask, String transType, String atmId, String... currency) {
            String currBuff = currency.length > 0 ? currency[0] : "643";
            String query = """
                    select account_number_nzr
                    from accounting a
                    inner join devices_acc da on a.branch_bank_nzr = da.base_branch and a.currency_code = da.currency_code
                    where a.mask_file_clearing = ?
                    and a.trans_type = ?
                    and da.currency_code = ?
                    and da.atm_id =?
                    """;
            return first(batmTransAgr, getFirstColumnResults(batmTransAgr.query(query, fileMask, transType, currBuff, atmId)), "a.mask_file_clearing=" + fileMask + ", a.trans_type=" + transType + ", da.currency_code=" + currBuff + ", da.atm_id=" + atmId);
        }

        public static String getNzrAccountNumberForCorpCards(String fileMask, String transType, String... currency) {
            String currBuff = currency.length > 0 ? currency[0] : "643";
            String query = """
                    select account_number_nzr
                    from accounting a
                    where a.mask_file_clearing = ?
                    and a.trans_type = ?
                    and a.currency_code = ?
                                      
                    """;
            return first(batmTransAgr, getFirstColumnResults(batmTransAgr.query(query, fileMask, transType, currBuff)), "a.mask_file_clearing=" + fileMask + ", a.trans_type=" + transType + ", a.currency_code=" + currBuff);
        }

        public static String getTransactionDescription(String fileMask, String transType, String atmId) {
            String query = """
                    select appointment
                    from accounting a
                    inner join devices_acc da on a.branch_bank_nzr = da.base_branch and a.currency_code = da.currency_code
                    where a.mask_file_clearing = ?
                    and a.trans_type = ?
                    and da.currency_code = '643'
                    and da.atm_id =?
                    """;
            return first(batmTransAgr, getFirstColumnResults(batmTransAgr.query(query, fileMask, transType, atmId)), "a.mask_file_clearing=" + fileMask + ", a.trans_type=" + transType + ", da.atm_id=" + atmId);
        }

        public static String getTransactionDescriptionForCorpCards(String fileMask, String transType) {
            String query = """
                    select appointment
                    from accounting a
                    where a.mask_file_clearing = ?
                    and a.trans_type = ?
                    and a.currency_code = '643'
                    """;
            return first(batmTransAgr, getFirstColumnResults(batmTransAgr.query(query, fileMask, transType)), "a.mask_file_clearing=" + fileMask + ", a.trans_type=" + transType);
        }

        public static Map<String, Object> getAccountRegisterIdAndType(String atmId, String... currency) {
            String currBuff = currency.length > 0 ? currency[0] : "643";
            String query = """
                    select account_register, account_register_type
                    from devices_acc da
                    where atm_id = ?
                    and currency_code = ?
                    """;
            return first(batmTransAgr, batmTransAgr.query(query, atmId, currBuff), "atm_id=" + atmId + ", currency_code=" + currBuff);
        }

        public static Map<String, String> getVkusCodes() {
            Map<String, String> result = new HashMap<>();
            String query = """
                        select mask_file_clearing, trans_type, vkus_code
                        from code_vkus cv
                    """;
            for (var line : batmTransAgr.query(query)) {
                result.put(line.get("mask_file_clearing").toString() + line.get("trans_type").toString(), line.get("vkus_code").toString());
            }
            return result;
        }

        public static Map<String, Object> getBranchAndBaseBranchCodes(String atmId) {
            String query = """
                        select da.base_branch, bm.branch_2
                        from devices_acc da
                        inner join branch_map bm on da.base_branch = bm.branch_5
                        where da.atm_id = ?
                        and da.currency_code = '643'
                    """;
            return first(batmTransAgr, batmTransAgr.query(query, atmId), "da.atm_id=" + atmId);
        }

        public static List<String> getTerminalIdsToAggregator(boolean migrated, boolean... log) {
            String bool = migrated ? "T" : "F";
            boolean logBuff = log.length <= 0 || log[0];
            String query1 = """
                    select atm_id
                    from pilot_accounting_devices
                    where is_agregator = 'T'
                    """;
            List<String> aggregatorAtms = getFirstColumnResults((logBuff ? batmTransAgr.query(query1) : batmTransAgr.queryQuiet(query1)));
            String query2 = """
                    select atm_id
                    from device
                    where atm_id = ANY(?)
                    and atm_migration = ?
                    """;
            return getFirstColumnResults((logBuff ? batmClearing.query(query2, aggregatorAtms, bool)
                    : batmClearing.queryQuiet(query2, aggregatorAtms, bool)));
        }

        public static List<String> getTerminalIdsToGenerator() {
            String query1 = """
                    select atm_id
                    from pilot_accounting_devices
                    where is_generator = 'T'
                    """;
            List<String> aggregatorAtms = getFirstColumnResults(batmTransAgr.query(query1));
            String query2 = """
                    select atm_id
                    from device
                    where atm_id = ANY(?)
                    and atm_migration = 'T'
                    """;
            return getFirstColumnResults(batmClearing.query(query2, aggregatorAtms));
        }
    }

    public static class TransAgrSrv {
        private TransAgrSrv() {
        }

        /**
         * @return trans_id и status всех операций transaction_gp, у которых status не равен status (без ожидания)
         */
        public static List<Map<String, Object>> findTransactionGpNotInStatus(String status) {
            String query = """
                    select trans_id, status
                    from transaction_gp
                    where status <> ?
                    """;
            return batmTransAgrSrv.query(query, status);
        }

        /**
         * @return trans_id случайной операции transaction_gp в статусе status
         */
        public static String getRandomTransactionGpIdInStatus(String status) {
            String query = """
                    select trans_id
                    from transaction_gp
                    where status = ?
                    order by random()
                    limit 1
                    """;
            return first(batmTransAgrSrv, getFirstColumnResults(batmTransAgrSrv.query(query, status)), "transaction_gp status=" + status);
        }

        public static void setTransactionGpStatus(String transId, String status) {
            String query = """
                    update transaction_gp
                    set status = ?
                    where trans_id = ?
                    """;
            batmTransAgrSrv.executeUpdate(query, status, transId);
        }

        public static Map<String, Object> getTransactionGpData(String id) {
            String query = """
                    select *
                    from transaction_gp
                    where trans_id = ?
                    """;
            return first(batmTransAgrSrv, batmTransAgrSrv.awaitRows(query, Duration.ofSeconds(TIMEOUT), id), "trans_id=" + id);
        }

        public static Map<String, Object> getInstructionGpData(String id) {
            String query = """
                    select *
                    from instruction_gp
                    where trans_id = ?
                    """;
            return first(batmTransAgrSrv, batmTransAgrSrv.awaitRows(query, Duration.ofSeconds(TIMEOUT), id), "trans_id=" + id);
        }

        public static Map<String, Object> getAccountingGpData(String id) {
            String query = """
                    select *
                    from accounting_gp
                    where id_transaction = ?
                    """;
            return first(batmTransAgrSrv, batmTransAgrSrv.awaitRows(query, Duration.ofSeconds(TIMEOUT), id), "id_transaction=" + id);
        }

        public static Map<String, Object> getClearingData(String id) {
            String query = """
                    select *
                    from clearing_data
                    where id = ?
                    """;
            return first(batmTransAgrSrv, batmTransAgrSrv.awaitRows(query, Duration.ofSeconds(TIMEOUT), id), "id=" + id);
        }

        public static String getCurrentBankDate() {
            String query = """
                    select operday
                    from current_operday
                    """;
            return first(batmTransAgrSrv, getFirstColumnResults(batmTransAgrSrv.query(query)), "current_operday");
        }

        public static void setCurrentBankDate(String date) {
            String query = """
                        update current_operday
                        set operday = ?
                    """;
            batmTransAgrSrv.executeUpdate(query, date);
        }

        public static String getBranchCodeByAbsBaseBranch(String absBaseBranch) {
            String query = """
                    select branch_code
                    from branch_transit
                    where branch_code_transit = ?
                    """;
            return batmTransAgrSrv.queryFirstField(query, absBaseBranch);
        }

        public static String getRandomBranchCode(String... excludeOf) {
            String query = """
                    select branch_code
                    from branch_transit
                    """;
            List<String> branchCodes = getFirstColumnResults(batmTransAgrSrv.query(query));
            if (excludeOf.length > 0)
                branchCodes.remove(excludeOf[0]);
            return CommonHelper.getRandomFromList(branchCodes);
        }
    }

    public static class OperSior {
        private OperSior() {
        }

        public static String getValidCreditProductRegId() {
            String query = """
                    select distinct credit_product_reg_id
                    from operation
                    where status = 'SUCCESS'
                    and credit_product_reg_id notnull
                    and register_type_kt = '60323_ProchDebitor_NedostachaUS'
                    """;
            return CommonHelper.getRandomFromList(getFirstColumnResults(batmOperSior.query(query)));
        }

        public static String getValidDebitProductRegId() {
            String query = """
                    select distinct debit_product_reg_id
                    from operation
                    where status = 'SUCCESS'
                    and debit_product_reg_id notnull
                    and register_type_dt = '20208_USBanka'
                    """;
            return CommonHelper.getRandomFromList(getFirstColumnResults(batmOperSior.query(query)));
        }

        /**
         * @return credit_product_reg_id успешной операции с регистром получателя типа registerTypeKt
         */
        public static String getValidCreditProductRegId(String registerTypeKt) {
            String query = """
                    select distinct credit_product_reg_id
                    from operation
                    where status = 'SUCCESS'
                    and credit_product_reg_id notnull
                    and register_type_kt = ?
                    """;
            return CommonHelper.getRandomFromList(getFirstColumnResults(batmOperSior.query(query, registerTypeKt)));
        }

        /**
         * @return financial_transaction операции msgId, дождавшись статуса status
         */
        public static Map<String, Object> awaitFinancialTransactionStatus(String msgId, String status, long timeoutSec) {
            String query = """
                    select ft.sent_to_dp, ft.status, ft.updated, ft.id
                    from operation o
                    inner join financial_transaction ft on o.financial_transaction_id = ft.id
                    where o.message_id = ? and ft.status = ?
                    """;
            return first(batmOperSior, batmOperSior.awaitRows(query, Duration.ofSeconds(timeoutSec), msgId, status),
                    "o.message_id=" + msgId + ", financial_transaction.status=" + status);
        }

        /**
         * @return financial_instruction операции msgId, дождавшись статуса status
         */
        public static Map<String, Object> awaitFinancialInstructionStatus(String msgId, String status, long timeoutSec) {
            String query = """
                    select fi.sent_to_dp, fi.status, fi.updated, fi.id
                    from operation o
                    inner join financial_instruction fi on o.financial_instruction_id = fi.id
                    where o.message_id = ? and fi.status = ?
                    """;
            return first(batmOperSior, batmOperSior.awaitRows(query, Duration.ofSeconds(timeoutSec), msgId, status),
                    "o.message_id=" + msgId + ", financial_instruction.status=" + status);
        }

        public static Map<String, Object> getFinancialTransactionData(String msgId) {
            String query = """
                    select ft.sent_to_dp, ft.status, ft.updated, ft.id
                    from operation o
                    inner join financial_transaction ft on o.financial_transaction_id = ft.id
                    where o.message_id = ?
                    """;
            return first(batmOperSior, batmOperSior.query(query, msgId), "o.message_id=" + msgId);
        }

        public static Map<String, Object> getFinancialInstructionData(String msgId) {
            String query = """
                    select fi.sent_to_dp, fi.status, fi.updated, fi.id
                    from operation o
                    inner join financial_instruction fi on o.financial_instruction_id = fi.id
                    where o.message_id = ?
                    """;
            return first(batmOperSior, batmOperSior.query(query, msgId), "o.message_id=" + msgId);
        }

        public static Map<String, Object> getOperationData(String msgId) {
            String query = """
                    select *
                    from operation
                    where message_id = ?
                    """;
            return first(batmOperSior, batmOperSior.awaitRows(query, Duration.ofSeconds(TIMEOUT), msgId), "message_id=" + msgId);
        }
    }
}
