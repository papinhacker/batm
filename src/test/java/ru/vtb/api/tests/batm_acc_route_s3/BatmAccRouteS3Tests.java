package ru.vtb.api.tests.batm_acc_route_s3;

import io.qameta.allure.TmsLink;
import org.testng.Assert;
import org.testng.annotations.Test;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.core.common.Groups;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.BatmAccRouteS3InBatmTransAgrDataRootMessage;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.TransactionsItem;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.generator.BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator;
import ru.vtb.core.models.kafka.batm_acc_route_s3_out_batm_trans_agr_result.BatmAccRouteS3OutBatmTransAgrResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_in_batm_acc_route_s3_load_result.BatmZodInBatmAccRouteS3LoadResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.BatmZodOutBatmAccRouteS3EventRootMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.generators.BatmZodOutBatmAccRouteS3EventRootMessageGenerator;
import ru.vtb.core.utils.CSVUtils;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.KafkaHelper;
import ru.vtb.core.utils.kafka.Described;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static ru.vtb.core.data.static_data.KafkaTopic.*;
import static ru.vtb.core.data.static_data.MapsKeysConstants.*;
import static ru.vtb.core.data.static_data.S3Constants.AGGREGATION;
import static ru.vtb.core.data.static_data.S3Constants.IF_BATM_AGR_OUT;

public class BatmAccRouteS3Tests extends BaseAPIState {

    /** Робот разбора transaction_files запускается по крону раз в 5 минут */
    private static final long ROBOT_TIMEOUT_SEC = 480;
    private static final int CSV_BODY_FIELDS = 49;

    @Test(groups = {Groups.BATM_ACC_ROUTE_S3}, description = "Отправка сообщения содержащую проводку")
    @TmsLink("BATM-303")
    public void testBATM303() {
        var msg = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.generate(ThreadLocalRandom.current().nextInt(2, 5));
        String incomingMessage = CommonHelper.serializeToJsonStringIgnoringNullableFields(msg);
        KafkaHelper.sendMessage(BATM_ACC_ROUTE_S3_IN_BATM_TRANS_AGR_DATA, incomingMessage);

        // робот разбирает файлы раз в 5 минут — сразу после записи статус ещё new
        var data = DBHelper.BatmAccRouteS3.getAccRouteS3TransactionFileDataByMessageId(msg.getMessageId());
        softAssertEquals(data.get("message_id"), msg.getMessageId(), "В бд неверно записалось поле 'message_id'");
        softAssertEquals(data.get("status"), "new", "В бд неверно записалось поле 'status'");
        softCheck("Поле 'income_message' должно содержать json принятого сообщения",
                () -> assertThatJson(String.valueOf(data.get("income_message"))).isEqualTo(incomingMessage));

        checkAggregatorResult(awaitAggregatorResult(msg.getMessageId(), ROBOT_TIMEOUT_SEC), "SUCCESS");

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ACC_ROUTE_S3}, description = "Успешный разбор сообщения")
    @TmsLink("BATM-304")
    public void testBATM304() {
        var msg = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.generate(ThreadLocalRandom.current().nextInt(2, 10));
        KafkaHelper.sendMessage(BATM_ACC_ROUTE_S3_IN_BATM_TRANS_AGR_DATA, CommonHelper.serializeToJsonStringIgnoringNullableFields(msg));

        String originalMessageId = msg.getMessageId();
        checkAggregatorResult(awaitAggregatorResult(originalMessageId, ROBOT_TIMEOUT_SEC), "SUCCESS");

        var fileData = DBHelper.BatmAccRouteS3.awaitAccRouteS3TransactionFileStatus(originalMessageId, "completed");
        List<TransactionsItem> actualBodies = new ArrayList<>();
        for (var row : DBHelper.BatmAccRouteS3.getAccRouteS3TransactionsDataByTransactionFileId(fileData.get("id").toString())) {
            actualBodies.add(fromTransactionsRow(row));
        }
        List<TransactionsItem> expectedBodies = new ArrayList<>(msg.getTransactions());
        Collections.sort(expectedBodies);
        Collections.sort(actualBodies);

        // atm_id в маппинге кейса нет
        softCheck("Записи о транзакциях в бд не соответствуют отправленным проводкам",
                () -> assertThat(actualBodies).usingRecursiveComparison().ignoringFields("atmId").isEqualTo(expectedBodies));

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ACC_ROUTE_S3}, description = "Неуспешный разбор сообщения")
    @TmsLink("BATM-305")
    public void testBATM305() {
        var msg = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.generate(ThreadLocalRandom.current().nextInt(2, 5));
        var body = msg.getTransactions();
        body.get(ThreadLocalRandom.current().nextInt(body.size())).setOperationCodeType(null);
        KafkaHelper.sendMessage(BATM_ACC_ROUTE_S3_IN_BATM_TRANS_AGR_DATA, CommonHelper.serializeToJsonStringIgnoringNullableFields(msg));

        String originalMessageId = msg.getMessageId();
        checkAggregatorResult(awaitAggregatorResult(originalMessageId, ROBOT_TIMEOUT_SEC), "FAILURE");

        var fileData = DBHelper.BatmAccRouteS3.awaitAccRouteS3TransactionFileStatus(originalMessageId, "error");
        softAssertTrue(DBHelper.BatmAccRouteS3.findAccRouteS3TransactionsByTransactionFileId(fileData.get("id").toString()).isEmpty(),
                "В БД не должно быть записей о транзакциях");

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ACC_ROUTE_S3, Groups.SERIAL}, description = "Формирование и отправка файла в агрегатор с уникальным file_name")
    @TmsLink("BATM-306")
    public void testBATM306() {
        String bankingDate = DBHelper.TransAgr.getCurrentBankDate();
        int streamType = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType();
        String branchCode = DBHelper.BatmAccRouteS3.getRandomBranchWithoutUnsentTransactions(streamType, bankingDate);
        List<TransactionsItem> expected = ofStream(sendPostingsAndAwaitParsed(branchCode), streamType);

        String csvFilename = newCsvFilename(streamType, branchCode);
        var zodMsg = sendZodEvent(csvFilename, streamType, branchCode);

        List<String[]> csv = CSVUtils.parse(s3Service.getObject(IF_BATM_AGR_OUT, AGGREGATION + csvFilename, long_timeout));
        checkAggregatorCSVFile(csv, expected, streamType, bankingDate);
        checkLoadResult(awaitZodLoadResult(zodMsg.getMessageId(), orcTimeout), "SUCCESS");
        checkMarkedWithFileName(csvFilename, expected);

        // шаг 2: невыгруженных записей филиала больше нет
        var noDataMsg = sendZodEvent(newCsvFilename(streamType, branchCode), streamType, branchCode);
        checkLoadResult(awaitZodLoadResult(noDataMsg.getMessageId(), orcTimeout), "NO_DATA_FOR_AGREGATOR");

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ACC_ROUTE_S3, Groups.SERIAL}, description = "Формирование и отправка файла в агрегатор с повторяющимся file_name")
    @TmsLink("BATM-307")
    public void testBATM307() {
        String bankingDate = DBHelper.TransAgr.getCurrentBankDate();
        int streamType = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType();
        String branchCode = DBHelper.BatmAccRouteS3.getRandomBranchWithoutUnsentTransactions(streamType, bankingDate);
        List<TransactionsItem> firstPostings = ofStream(sendPostingsAndAwaitParsed(branchCode), streamType);

        String csvFilename = newCsvFilename(streamType, branchCode);
        var firstZodMsg = sendZodEvent(csvFilename, streamType, branchCode);
        s3Service.getObject(IF_BATM_AGR_OUT, AGGREGATION + csvFilename, long_timeout);
        checkLoadResult(awaitZodLoadResult(firstZodMsg.getMessageId(), orcTimeout), "SUCCESS");

        // новые невыгруженные записи того же филиала и потока не должны попасть в повторный файл
        sendPostingsAndAwaitParsed(branchCode);

        s3Service.deleteObject(IF_BATM_AGR_OUT, AGGREGATION + csvFilename);
        var repeatZodMsg = sendZodEvent(csvFilename, streamType, branchCode);

        List<String[]> csv = CSVUtils.parse(s3Service.getObject(IF_BATM_AGR_OUT, AGGREGATION + csvFilename, long_timeout));
        checkAggregatorCSVFile(csv, firstPostings, streamType, bankingDate);
        checkLoadResult(awaitZodLoadResult(repeatZodMsg.getMessageId(), orcTimeout), "SUCCESS");
        checkMarkedWithFileName(csvFilename, firstPostings);

        softAssertAll();
    }

    /**
     * Отправляет пары проводок филиала и ждёт успешного разбора файла роботом.
     */
    private BatmAccRouteS3InBatmTransAgrDataRootMessage sendPostingsAndAwaitParsed(String branchCode) {
        var msg = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.generate(
                ThreadLocalRandom.current().nextInt(2, 5), Map.of(ABS_BRANCH, branchCode));
        KafkaHelper.sendMessage(BATM_ACC_ROUTE_S3_IN_BATM_TRANS_AGR_DATA, CommonHelper.serializeToJsonStringIgnoringNullableFields(msg));
        var result = awaitAggregatorResult(msg.getMessageId(), ROBOT_TIMEOUT_SEC);
        Assert.assertEquals(result.getStatus(), "SUCCESS", "Файл с проводками не разобран (предусловие)");
        return msg;
    }

    private static List<TransactionsItem> ofStream(BatmAccRouteS3InBatmTransAgrDataRootMessage msg, int streamType) {
        return msg.getTransactions().stream().filter(t -> t.getStreamType() == streamType).toList();
    }

    private static String newCsvFilename(int streamType, String branchCode) {
        String csvFilename = BatmZodOutBatmAccRouteS3EventRootMessageGenerator.generateRandomAggregatorCSVFilename(Map.of(
                STREAM_TYPE, Integer.toString(streamType),
                ABS_BRANCH, branchCode));
        Assert.assertTrue(DBHelper.BatmAccRouteS3.findAccRouteS3TransactionsByFileName(csvFilename).isEmpty(),
                "Имя файла '%s' уже есть в transactions (предусловие)".formatted(csvFilename));
        return csvFilename;
    }

    private static BatmZodOutBatmAccRouteS3EventRootMessage sendZodEvent(String csvFilename, int streamType, String branchCode) {
        var zodMsg = BatmZodOutBatmAccRouteS3EventRootMessageGenerator.generate(Map.of(
                CSV_FILENAME, csvFilename,
                STREAM_TYPE, Integer.toString(streamType),
                ABS_BRANCH, branchCode));
        KafkaHelper.sendMessage(BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_EVENT, CommonHelper.serializeToJsonStringIgnoringNullableFields(zodMsg));
        return zodMsg;
    }

    /**
     * Файл целиком: заголовок, строки тела ровно по проводкам (в любом порядке), подвал с числом строк.
     */
    private void checkAggregatorCSVFile(List<String[]> csv, List<TransactionsItem> expected, int streamType, String bankingDate) {
        String expectedHeader = String.join("\t", "#HDR", "", "", "", "",
                CommonHelper.parseDateFromPatternToAnotherPattern("yyyy-MM-dd", "dd/MM/yyyy", bankingDate),
                Integer.toString(streamType), "Way4");
        List<String> expectedBody = expected.stream().map(BatmAccRouteS3Tests::csvBodyLine).toList();
        String expectedFooter = String.join("\t", "#FTR", Integer.toString(expected.size()));

        List<String> lines = csv.stream().map(fields -> String.join("\t", fields)).toList();
        softCheck("CSV файл для агрегатора: строк должно быть %d (заголовок, тело, подвал)".formatted(expected.size() + 2),
                () -> assertThat(lines).hasSize(expected.size() + 2));
        if (lines.isEmpty()) {
            return;
        }
        softAssertEquals(lines.get(0), expectedHeader, "Заголовок CSV файла для агрегатора неверен");
        softAssertEquals(lines.get(lines.size() - 1), expectedFooter, "Подвал CSV файла для агрегатора неверен");
        List<String> body = lines.size() > 2 ? lines.subList(1, lines.size() - 1) : List.of();
        softCheck("Тело CSV файла для агрегатора не соответствует отправленным проводкам потока " + streamType,
                () -> assertThat(body).containsExactlyInAnyOrderElementsOf(expectedBody));
    }

    private static String csvBodyLine(TransactionsItem t) {
        String amount = String.format(Locale.US, "%.2f", t.getAmount());
        String[] fields = new String[CSV_BODY_FIELDS];
        Arrays.fill(fields, "");
        fields[0] = "#DTL";
        fields[1] = t.getOperationCodeType();
        fields[2] = t.getAggregationId();
        fields[3] = t.getBranchCode();
        fields[4] = "N";
        fields[5] = t.getAccount();
        fields[6] = t.getCurrency();
        fields[7] = amount;
        fields[11] = t.getCurrency();
        fields[12] = amount;
        fields[14] = "A";
        fields[48] = t.getGlCode();
        return String.join("\t", fields);
    }

    /**
     * Записи, попавшие в файл, размечены его именем — и только они.
     */
    private void checkMarkedWithFileName(String csvFilename, List<TransactionsItem> expected) {
        List<String> marked = DBHelper.BatmAccRouteS3.findAccRouteS3TransactionsByFileName(csvFilename).stream()
                .map(row -> row.get("aggregation_id") + "/" + row.get("account_number"))
                .toList();
        List<String> expectedKeys = expected.stream().map(t -> t.getAggregationId() + "/" + t.getAccount()).toList();
        softCheck("Поле file_name в transactions должно быть заполнено ровно у выгруженных записей",
                () -> assertThat(marked).containsExactlyInAnyOrderElementsOf(expectedKeys));
    }

    private static TransactionsItem fromTransactionsRow(Map<String, Object> row) {
        return TransactionsItem.builder()
                .glCode(String.valueOf(row.get(GL_CODE)))
                .aggregationId(String.valueOf(row.get("aggregation_id")))
                .streamType(Integer.parseInt(String.valueOf(row.get("stream_type"))))
                .account(String.valueOf(row.get("account_number")))
                .operationCodeType(String.valueOf(row.get("cbo")))
                .operationDay(String.valueOf(row.get("operation_date")))
                .branchCode(String.valueOf(row.get("branch_code")))
                .currency(String.valueOf(row.get("currency")))
                .amount(Double.parseDouble(String.valueOf(row.get("amount"))))
                .build();
    }

    private void checkAggregatorResult(BatmAccRouteS3OutBatmTransAgrResultRootMessage result, String status) {
        softAssertEquals(result.getEventType(), "dataMart", "В уведомлении о разборе неверный eventType");
        softAssertEquals(result.getStatus(), status, "В уведомлении о разборе неверный status");
    }

    private void checkLoadResult(BatmZodInBatmAccRouteS3LoadResultRootMessage result, String status) {
        softAssertEquals(result.getEventType(), "agregator", "В ответе ЗОД неверный eventType");
        softAssertEquals(result.getStatus(), status, "В ответе ЗОД неверный status");
    }

    private BatmAccRouteS3OutBatmTransAgrResultRootMessage awaitAggregatorResult(String originalMessageId, long timeoutInSecs) {
        return KafkaHelper.await(BATM_ACC_ROUTE_S3_OUT_BATM_TRANS_AGR_RESULT, BatmAccRouteS3OutBatmTransAgrResultRootMessage.class,
                Described.of("originalMessageId=" + originalMessageId, m -> originalMessageId.equals(m.getOriginalMessageId())),
                Duration.ofSeconds(timeoutInSecs));
    }

    private BatmZodInBatmAccRouteS3LoadResultRootMessage awaitZodLoadResult(String originalMessageId, long timeoutInSecs) {
        return KafkaHelper.await(BATM_ZOD_IN_BATM_ACC_ROUTE_S3_LOAD_RESULT, BatmZodInBatmAccRouteS3LoadResultRootMessage.class,
                Described.of("originalMessageId=" + originalMessageId, m -> originalMessageId.equals(m.getOriginalMessageId())),
                Duration.ofSeconds(timeoutInSecs));
    }
}
