package ru.vtb.api.tests.batm_zod;

import io.qameta.allure.TmsLink;
import org.testng.Assert;
import org.testng.annotations.Test;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.b2l.B2LMask;
import ru.vtb.core.common.Groups;
import ru.vtb.core.data.static_data.KafkaTopic;
import ru.vtb.core.models.common.CommonModelHelper;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.generator.BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator;
import ru.vtb.core.models.kafka.batm_acc_route_s3_out_batm_trans_agr_result.BatmAccRouteS3OutBatmTransAgrResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_in_batm_acc_route_s3_load_result.BatmZodInBatmAccRouteS3LoadResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_in_batm_clearing_clearing_day.BatmZodInBatmClearingClearingDayRootMessage;
import ru.vtb.core.models.kafka.batm_zod_in_batm_trans_agr_zod_result.BatmZodInBatmTransAgrZodResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_oper_day.ZodCheckDayBlockResultMessage;
import ru.vtb.core.models.kafka.batm_zod_oper_day.ZodOperDayRequestMessage;
import ru.vtb.core.models.kafka.batm_zod_oper_day.ZodTransControlResultMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.BatmZodOutBatmAccRouteS3EventRootMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.generators.BatmZodOutBatmAccRouteS3EventRootMessageGenerator;
import ru.vtb.core.models.kafka.batm_zod_out_batm_trans_agr_zod.BatmZodOutBatmTransAgrZodRootMessage;
import ru.vtb.core.models.kafka.sutp_events.SutpEventsRootMessage;
import ru.vtb.core.models.kafka.sutp_to_batm.ParametersItem;
import ru.vtb.core.models.kafka.sutp_to_batm.SutpToBatmRootMessage;
import ru.vtb.core.utils.B2LHelper;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.Dates;
import ru.vtb.core.utils.KafkaHelper;
import ru.vtb.core.utils.kafka.Described;

import java.io.File;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.vtb.core.data.static_data.KafkaTopic.*;
import static ru.vtb.core.data.static_data.MapsKeysConstants.*;
import static ru.vtb.core.data.static_data.S3Constants.BATM_OUTPUT;
import static ru.vtb.core.data.static_data.S3Constants.IF_BATM_WAY_IN;

/**
 * batm_zod: события СУТП. Все тесты меняют общее состояние стенда (операционный день, клиринг, блокировка ОД) — группа serial.
 * Исходящие сообщения batm_zod сервисам ищутся по oper_day_close_event.message_id связанного события (sutp_request_id = requestId),
 * события в sutp-events — по referenceId = requestId и eventName.
 */
public class BatmZodTests extends BaseAPIState {

    private static final String TRANS_AGR = "batm_transactions_agr";
    private static final String ROUTE_PP = "batm_acc_route_pp";
    private static final String ROUTE_S3 = "batm_acc_route_s3";
    private static final String BATM_SYSTEM_CODE = "2213";
    private static final String BATM_SYSTEM_NAME = "Бэк-офис УС и АДМ";
    private static final String ALL_BRANCHES = "00000";
    /** Робот разбора route_s3 и повторные опросы batm_zod — раз в 5 минут */
    private static final long ROBOT_TIMEOUT_SEC = 480;

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка обработки сообщения о выгрузке в Агрегатор")
    @TmsLink("BATM-257")
    public void testBATM257() {
        String bankingDate = DBHelper.TransAgr.getCurrentBankDate();
        int streamType = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType();
        String branchCode = DBHelper.BatmAccRouteS3.getRandomBranchWithoutUnsentTransactions(streamType, bankingDate);
        sendRouteS3PostingsAndAwaitParsed(branchCode);

        String sessionNumber = Integer.toString(ThreadLocalRandom.current().nextInt(1, 100));
        String fileName = BatmZodOutBatmAccRouteS3EventRootMessageGenerator.generateRandomAggregatorCSVFilename(Map.of(
                STREAM_TYPE, Integer.toString(streamType),
                ABS_BRANCH, branchCode));
        var request = sutpRequest("BATM-AggLoad", "Запрос на старт выгрузки проводок", bankingDate, branchCode, "2093", "СУТП")
                .sessionNumber(sessionNumber)
                .parameters(List.of(
                        ParametersItem.builder().key("flowType").value(Integer.toString(streamType)).build(),
                        ParametersItem.builder().key("fileName").value(fileName).build()))
                .build();
        KafkaHelper.sendMessage(SUTP_TO_BATM, request, false);
        String requestId = request.getRequestId();

        var start = awaitSutpEvent(requestId, "BATM-AggLoad-Start");
        checkSutpEvent(start, bankingDate, branchCode, "Выгрузка проводок", "Выгрузка проводок запущена успешно");
        softAssertEquals(start.getSessionNumber(), sessionNumber, "В событии BATM-AggLoad-Start неверный sessionNumber");

        String messageId = DBHelper.Zod.messageIdOf(requestId, ROUTE_S3, long_timeout);
        var event = KafkaHelper.await(BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_EVENT, BatmZodOutBatmAccRouteS3EventRootMessage.class,
                Described.of("messageId=" + messageId, m -> messageId.equals(m.getMessageId())), Duration.ofSeconds(long_timeout));
        softAssertEquals(event.getEventName(), "BATM-AggLoad", "В событии route_s3 неверный eventName");
        softAssertEquals(event.getOperdayDate(), bankingDate, "В событии route_s3 неверный operdayDate");
        softAssertEquals(event.getBranchCode(), branchCode, "В событии route_s3 неверный branchCode");
        softAssertEquals(event.getSessionNumber(), sessionNumber, "В событии route_s3 неверный sessionNumber");
        softAssertEquals(event.getSystemCode(), BATM_SYSTEM_CODE, "В событии route_s3 неверный systemCode");
        softAssertEquals(routeS3Parameter(event, "bankingDate"), bankingDate, "В событии route_s3 неверный параметр bankingDate");
        softAssertEquals(routeS3Parameter(event, "flowType"), Integer.toString(streamType), "В событии route_s3 неверный параметр flowType");
        // правило имени файла в событии не проверяется (ответ пользователя) — только наличие
        softAssertNotNull(routeS3Parameter(event, "fileName"), "В событии route_s3 нет параметра fileName");

        var loadResult = KafkaHelper.await(BATM_ZOD_IN_BATM_ACC_ROUTE_S3_LOAD_RESULT, BatmZodInBatmAccRouteS3LoadResultRootMessage.class,
                Described.of("originalMessageId=" + messageId, m -> messageId.equals(m.getOriginalMessageId())), Duration.ofSeconds(orcTimeout));
        softAssertEquals(loadResult.getEventType(), "agregator", "В ответе route_s3 неверный eventType");
        softAssertEquals(loadResult.getStatus(), "SUCCESS", "В ответе route_s3 неверный status");

        var end = awaitSutpEvent(requestId, "BATM-AggLoad-End");
        checkSutpEvent(end, bankingDate, branchCode, "Выгрузка проводок", "Выгрузка проводок успешно завершена");

        var row = DBHelper.Zod.awaitSutpRequestStatus(requestId, "SUCCESS", long_timeout);
        softAssertNotNull(row.get("updated_at"), "В sutp_request не заполнено поле 'updated_at'");
        softAssertEquals(row.get("event_name"), "BATM-AggLoad", "В sutp_request неверное поле 'event_name'");
        softAssertEquals(String.valueOf(row.get("operday_date")), bankingDate, "В sutp_request неверное поле 'operday_date'");
        softAssertEquals(row.get("branch_code"), branchCode, "В sutp_request неверное поле 'branch_code'");
        softAssertEquals(row.get("session_number"), sessionNumber, "В sutp_request неверное поле 'session_number'");
        softAssertEquals(row.get("file_name"), fileName, "В sutp_request неверное поле 'file_name'");
        softAssertEquals(String.valueOf(row.get("flow_type")), Integer.toString(streamType), "В sutp_request неверное поле 'flow_type'");

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка успешного ЗОД в batm_transactions_agr")
    @TmsLink("BATM-351")
    public void testBATM351() {
        // общее состояние стенда (бизнес-дата) — исходное значение восстанавливается в finally; тест в группе serial.
        // Восстановление откатывает и переключение даты, сделанное сервисом по BATM-SwitchDay.
        String originalBankDate = originalBankDate();
        try {
            String currDay = CommonHelper.getCurrentDateInFormat("yyyy-MM-dd");
            DBHelper.TransAgrSrv.setCurrentBankDate(currDay);
            String requestId = sendSwitchDay(currDay);

            String messageId = DBHelper.Zod.messageIdOf(requestId, TRANS_AGR, long_timeout);
            KafkaHelper.await(BATM_ZOD_OUT_BATM_TRANS_AGR_ZOD, BatmZodOutBatmTransAgrZodRootMessage.class,
                    Described.of("messageId=" + messageId, m -> messageId.equals(m.getMessageId())), Duration.ofSeconds(long_timeout));

            var result = KafkaHelper.await(BATM_ZOD_IN_BATM_TRANS_AGR_ZOD_RESULT, BatmZodInBatmTransAgrZodResultRootMessage.class,
                    Described.of("originalMessageId=" + messageId, m -> messageId.equals(m.getOriginalMessageId())), Duration.ofSeconds(long_timeout));
            softAssertEquals(result.getStatusLoad(), "SUCCESS", "В ответе batm_transactions_agr неверный statusLoad");

            softAssertEquals(DBHelper.TransAgrSrv.getCurrentBankDate(), bankDateAfterSwitch(Dates.now()),
                    "Банковская дата не переключилась на текущую дату + 1");

            var row = DBHelper.Zod.awaitSutpRequestStatus(requestId, "SUCCESS", long_timeout);
            softAssertNotNull(row.get("updated_at"), "В sutp_request не заполнено поле 'updated_at'");

            softAssertAll();
        } finally {
            DBHelper.TransAgrSrv.setCurrentBankDate(originalBankDate);
        }
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка отслеживания рейсов клиринга BATM-LoadClearing-End")
    @TmsLink("BATM-616")
    public void testBATM616() {
        String originalBankDate = originalBankDate();
        ZonedDateTime now = Dates.now();
        String today = Dates.formatter("yyyy-MM-dd").format(now);
        String yesterday = Dates.formatter("yyyy-MM-dd").format(now.minusDays(1));

        List<Map<String, Object>> clearingBefore = DBHelper.Zod.getClearingControl();
        Map<String, Object> sutpStatusesBefore = new HashMap<>();
        for (String eventName : List.of("BATM-CurrentOperday", "BATM-LoadClearing-End")) {
            DBHelper.Zod.findSutpRequests(eventName, today)
                    .forEach(r -> sutpStatusesBefore.put(r.get("request_id").toString(), r.get("status")));
        }
        Assert.assertFalse(clearingBefore.isEmpty(), "В batm_zod.clearing_control нет отслеживаемых масок (предусловие)");
        List<String> masks = clearingBefore.stream().map(r -> r.get("clearing_file").toString()).toList();
        try {
            // предусловие: операционный день переключён на текущий (BATM-351) — BATM-CurrentOperday за сегодня в IN_PROGRESS
            DBHelper.TransAgrSrv.setCurrentBankDate(yesterday);
            DBHelper.Zod.awaitSutpRequestStatus(sendSwitchDay(yesterday), "SUCCESS", long_timeout);
            var currentOperday = DBHelper.Zod.awaitSutpRequest("BATM-CurrentOperday", today, "IN_PROGRESS", long_timeout);
            // рейсы считаются только присланные тестом
            masks.forEach(mask -> DBHelper.Zod.setClearingReceived(mask, null));

            for (int i = 0; i < masks.size(); i++) {
                String mask = masks.get(i);
                String fileName = uploadClearingFile(mask, now);
                var clearingDay = KafkaHelper.await(BATM_ZOD_IN_BATM_CLEARING_CLEARING_DAY, BatmZodInBatmClearingClearingDayRootMessage.class,
                        Described.of("clearingFile=" + fileName, m -> fileName.equals(m.getClearingFile())), Duration.ofSeconds(orcTimeout));
                softAssertEquals(clearingDay.getSystemSource(), "batm_clearing", "В clearing_day неверный systemSource");
                if (i < masks.size() - 1) {
                    // после последней маски date_received очищается у всех
                    DBHelper.Zod.awaitClearingReceived(mask, today, long_timeout);
                }
            }

            softAssertFalse(DBHelper.Zod.awaitClearingControlCleared(long_timeout).isEmpty(),
                    "После получения всех рейсов в clearing_control не очистилась колонка date_received");
            DBHelper.Zod.awaitSutpRequestStatus(currentOperday.get("request_id").toString(), "SUCCESS", long_timeout);
            DBHelper.Zod.awaitSutpRequest("BATM-LoadClearing-End", today, "SUCCESS", long_timeout);

            // событие порождено сервисом, связи с запросом теста нет — ищется по имени и дню
            var end = KafkaHelper.await(SUTP_EVENTS, SutpEventsRootMessage.class,
                    Described.of("eventName=BATM-LoadClearing-End, operdayDate=" + today,
                            m -> "BATM-LoadClearing-End".equals(m.getEventName()) && today.equals(m.getOperdayDate())),
                    Duration.ofSeconds(long_timeout));
            softAssertNotNull(end.getRequestId(), "В событии BATM-LoadClearing-End нет requestId");
            softAssertEquals(end.getDescription(), "Получен финальный рейс Clearing от МультиКарта за ОД",
                    "В событии BATM-LoadClearing-End неверный description");
            softAssertEquals(end.getSystemCode(), BATM_SYSTEM_CODE, "В событии BATM-LoadClearing-End неверный systemCode");
            softAssertEquals(end.getSystemName(), BATM_SYSTEM_NAME, "В событии BATM-LoadClearing-End неверный systemName");

            softAssertAll();
        } finally {
            DBHelper.TransAgrSrv.setCurrentBankDate(originalBankDate);
            clearingBefore.forEach(r -> DBHelper.Zod.setClearingReceived(r.get("clearing_file").toString(), r.get("date_received")));
            for (String eventName : List.of("BATM-CurrentOperday", "BATM-LoadClearing-End")) {
                for (var r : DBHelper.Zod.findSutpRequests(eventName, today)) {
                    String requestId = r.get("request_id").toString();
                    if (sutpStatusesBefore.containsKey(requestId)) {
                        DBHelper.Zod.setSutpRequestStatus(requestId, Objects.toString(sutpStatusesBefore.get(requestId)));
                    } else {
                        DBHelper.Zod.deleteSutpRequest(requestId);
                    }
                }
            }
        }
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка события BATM-AllOperationsComplete, Нет отложенных операций")
    @TmsLink("BATM-617")
    public void testBATM617() {
        String operDate = DBHelper.TransAgr.getCurrentBankDate();
        // предусловие: в route_s3 всё выгружено в агрегатор (в т.ч. остатки других тестов)
        exportUnsentRouteS3(operDate);

        String requestId = sendAllOperationsComplete(operDate);
        checkAllOperationsCompleteStarted(requestId, operDate);

        checkTransControl(requestId, TRANS_AGR, BATM_ZOD_OUT_BATM_TRANSACTIONS_AGR_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_TRANSACTIONS_AGR_TRANS_CONTROL, operDate, long_timeout);
        checkSignSourceOfOthers(requestId);
        checkTransControl(requestId, ROUTE_PP, BATM_ZOD_OUT_BATM_ACC_ROUTE_PP_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_ACC_ROUTE_PP_TRANS_CONTROL, operDate, long_timeout);
        checkTransControl(requestId, ROUTE_S3, BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_ACC_ROUTE_S3_TRANS_CONTROL, operDate, long_timeout);

        checkAllOperationsCompleteFinished(requestId, operDate);
        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка события BATM-AllOperationsComplete, Есть необработанные операции")
    @TmsLink("BATM-618")
    public void testBATM618() {
        String operDate = DBHelper.TransAgr.getCurrentBankDate();
        exportUnsentRouteS3(operDate);
        // необработанные операции — только в route_s3 (ответ пользователя): проводки разобраны, но не выгружены
        int streamType = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType();
        String branchCode = DBHelper.BatmAccRouteS3.getRandomBranchWithoutUnsentTransactions(streamType, operDate);
        sendRouteS3PostingsAndAwaitParsed(branchCode);

        String requestId = sendAllOperationsComplete(operDate);
        checkAllOperationsCompleteStarted(requestId, operDate);

        checkTransControl(requestId, TRANS_AGR, BATM_ZOD_OUT_BATM_TRANSACTIONS_AGR_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_TRANSACTIONS_AGR_TRANS_CONTROL, operDate, ROBOT_TIMEOUT_SEC);
        checkSignSourceOfOthers(requestId);
        checkTransControl(requestId, ROUTE_PP, BATM_ZOD_OUT_BATM_ACC_ROUTE_PP_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_ACC_ROUTE_PP_TRANS_CONTROL, operDate, ROBOT_TIMEOUT_SEC);

        // route_s3: пока проводки не выгружены — IN_PROGRESS, строка события не меняется
        String routeS3MessageId = DBHelper.Zod.messageIdOf(requestId, ROUTE_S3, long_timeout);
        var inProgress = KafkaHelper.await(BATM_ZOD_IN_BATM_ACC_ROUTE_S3_TRANS_CONTROL, ZodTransControlResultMessage.class,
                Described.of("originalMessageId=" + routeS3MessageId + ", status=IN_PROGRESS",
                        m -> routeS3MessageId.equals(m.getOriginalMessageId()) && "IN_PROGRESS".equals(m.getStatus())),
                Duration.ofSeconds(long_timeout));
        checkTransControlResult(inProgress, ROUTE_S3, operDate);
        var routeS3Row = DBHelper.Zod.getOperDayCloseEvent(requestId, ROUTE_S3);
        softAssertEquals(routeS3Row.get("status"), "IN_PROGRESS", "После ответа IN_PROGRESS статус события route_s3 не должен меняться");
        softAssertFalse(Boolean.parseBoolean(String.valueOf(routeS3Row.get("recieved"))),
                "После ответа IN_PROGRESS у события route_s3 не должен проставляться recieved");
        softAssertEquals(DBHelper.Zod.getSutpRequestData(requestId).get("status"), "IN_PROGRESS",
                "Пока есть необработанные операции, BATM-AllOperationsComplete должно быть IN_PROGRESS");

        exportUnsentRouteS3(operDate);
        checkTransControl(requestId, ROUTE_S3, BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_TRANS_CONTROL,
                BATM_ZOD_IN_BATM_ACC_ROUTE_S3_TRANS_CONTROL, operDate, ROBOT_TIMEOUT_SEC);

        checkAllOperationsCompleteFinished(requestId, operDate);
        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка события BATM-BlockOD, Нет ошибочных операций")
    @TmsLink("BATM-619")
    public void testBATM619() {
        var notExecuted = DBHelper.TransAgrSrv.findTransactionGpNotInStatus("Executed");
        Assert.assertTrue(notExecuted.isEmpty(),
                "Предусловие: все операции transaction_gp должны быть в статусе Executed, а не: " + notExecuted);
        checkBlockOD("SUCCESS");
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка события BATM-BlockOD, Есть ошибочные операции")
    @TmsLink("BATM-620")
    public void testBATM620() {
        String transId = DBHelper.TransAgrSrv.getRandomTransactionGpIdInStatus("Executed");
        DBHelper.TransAgrSrv.setTransactionGpStatus(transId, "Error");
        try {
            checkBlockOD("ERROR");
        } finally {
            DBHelper.TransAgrSrv.setTransactionGpStatus(transId, "Executed");
        }
    }

    /**
     * Шаги BATM-619/620. Блокировка ОД снимается переключением дня, затем восстанавливается исходная бизнес-дата.
     */
    private void checkBlockOD(String expectedStatus) {
        String operDate = DBHelper.TransAgr.getCurrentBankDate();
        String originalBankDate = originalBankDate();
        try {
            var request = sutpRequest("BATM-BlockOD", "Блокировка создания продуктовых операций", operDate, ALL_BRANCHES,
                    "2293", "СУТП ЗОД").build();
            KafkaHelper.sendMessage(SUTP_TO_BATM, request, false);
            String requestId = request.getRequestId();

            softAssertEquals(DBHelper.Zod.getSutpRequestData(requestId).get("event_name"), "BATM-BlockOD",
                    "В sutp_request не появилось событие BATM-BlockOD");
            var events = DBHelper.Zod.awaitOperDayCloseEvents(requestId, 2, long_timeout);
            softAssertEquals(events.size(), 2, "У BATM-BlockOD должно быть две записи oper_day_close_event");

            var start = awaitSutpEvent(requestId, "BATM-BlockOD-Start");
            checkSutpEvent(start, operDate, ALL_BRANCHES, "Блокировка создания продуктовых операций",
                    "Блокировка создания продуктовых операций");

            String checkMessageId = DBHelper.Zod.messageIdOf(requestId, TRANS_AGR, long_timeout);
            awaitOperDayRequest(BATM_ZOD_OUT_BATM_TRANSACTIONS_AGR_CHECK_DAY_BLOCK, checkMessageId, operDate);
            String blockMessageId = events.stream()
                    .filter(e -> !TRANS_AGR.equals(e.get("system_source")))
                    .map(e -> e.get("message_id").toString())
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Нет записи oper_day_close_event для batm_operations_sior"));
            awaitOperDayRequest(BATM_ZOD_OUT_BATM_OPERATIONS_SIOR_OPER_DAY_BLOCK, blockMessageId, operDate);

            var result = KafkaHelper.await(BATM_ZOD_IN_BATM_TRANSACTIONS_AGR_CHECK_DAY_BLOCK, ZodCheckDayBlockResultMessage.class,
                    Described.of("originalMessageId=" + checkMessageId, m -> checkMessageId.equals(m.getOriginalMessageId())),
                    Duration.ofSeconds(long_timeout));
            softAssertEquals(result.getStatus(), expectedStatus, "В ответе check_day_block неверный status");
            softAssertEquals(result.getOperDate(), operDate, "В ответе check_day_block неверный operDate");
            DBHelper.Zod.awaitOperDayCloseEventReceived(requestId, TRANS_AGR, expectedStatus, long_timeout);
            DBHelper.Zod.awaitSutpRequestStatus(requestId, "SUCCESS", long_timeout);

            var end = awaitSutpEvent(requestId, "BATM-BlockOD-End");
            checkSutpEvent(end, operDate, ALL_BRANCHES, "Блокировка создания продуктовых операций", "Блокировка ОД успешно завершена");

            softAssertAll();
        } finally {
            DBHelper.Zod.awaitSutpRequestStatus(sendSwitchDay(operDate), "SUCCESS", long_timeout);
            DBHelper.TransAgrSrv.setCurrentBankDate(originalBankDate);
        }
    }

    private String sendAllOperationsComplete(String operDate) {
        var request = sutpRequest("BATM-AllOperationsComplete", "Контроль завершенности фин.транзакций", operDate, ALL_BRANCHES,
                "2093", "SUTP").build();
        KafkaHelper.sendMessage(SUTP_TO_BATM, request, false);
        return request.getRequestId();
    }

    /**
     * BATM-617/618, шаги 1–2: событие в sutp_request, три связанных события, событие -Start.
     */
    private void checkAllOperationsCompleteStarted(String requestId, String operDate) {
        softAssertEquals(DBHelper.Zod.getSutpRequestData(requestId).get("event_name"), "BATM-AllOperationsComplete",
                "В sutp_request не появилось событие BATM-AllOperationsComplete");
        var events = DBHelper.Zod.awaitOperDayCloseEvents(requestId, 3, long_timeout);
        softCheck("У BATM-AllOperationsComplete должны быть связанные события batm_transactions_agr, batm_acc_route_pp, batm_acc_route_s3",
                () -> assertThat(events).extracting(e -> e.get("system_source"))
                        .containsExactlyInAnyOrder(TRANS_AGR, ROUTE_PP, ROUTE_S3));
        softCheck("oper_date связанных событий должна быть " + operDate,
                () -> assertThat(events).extracting(e -> String.valueOf(e.get("oper_date"))).containsOnly(operDate));

        var start = awaitSutpEvent(requestId, "BATM-AllOperationsComplete-Start");
        checkSutpEvent(start, operDate, ALL_BRANCHES, "Контроль завершенности фин.транзакций",
                "Старт проверки на наличие необработанных операций");
    }

    private void checkAllOperationsCompleteFinished(String requestId, String operDate) {
        softAssertEquals(DBHelper.Zod.awaitOperDayCloseEventsSignedBySutp(requestId, 3, long_timeout).size(), 3,
                "У всех связанных событий должно проставиться sign_sutp = true");
        var end = awaitSutpEvent(requestId, "BATM-AllOperationsComplete-End");
        checkSutpEvent(end, operDate, ALL_BRANCHES, "Контроль завершенности фин.транзакций",
                "Окончание проверки на наличие необработанных операций");
    }

    /**
     * Запрос batm_zod сервису и его успешный ответ: в БД status = SUCCESS, recieved = true.
     * Ответ ищется по message_id, который в БД на момент успешного ответа (повторный опрос мог прийти с новым).
     */
    private void checkTransControl(String requestId, String systemSource, KafkaTopic out, KafkaTopic in, String operDate,
                                   long resultTimeoutSec) {
        awaitOperDayRequest(out, DBHelper.Zod.messageIdOf(requestId, systemSource, long_timeout), operDate);
        var row = DBHelper.Zod.awaitOperDayCloseEventReceived(requestId, systemSource, "SUCCESS", resultTimeoutSec);
        String messageId = row.get("message_id").toString();
        var result = KafkaHelper.await(in, ZodTransControlResultMessage.class,
                Described.of("originalMessageId=" + messageId + ", status=SUCCESS",
                        m -> messageId.equals(m.getOriginalMessageId()) && "SUCCESS".equals(m.getStatus())),
                Duration.ofSeconds(long_timeout));
        checkTransControlResult(result, systemSource, operDate);
    }

    private void checkTransControlResult(ZodTransControlResultMessage result, String systemSource, String operDate) {
        softAssertEquals(result.getSystemSource(), systemSource, "В ответе trans_control неверный systemSource");
        softAssertEquals(result.getOperDate(), operDate, "В ответе trans_control неверный operDate");
    }

    /**
     * После успешного ответа batm_transactions_agr у остальных связанных событий sign_source = true.
     */
    private void checkSignSourceOfOthers(String requestId) {
        for (String systemSource : List.of(ROUTE_PP, ROUTE_S3)) {
            softAssertTrue(Boolean.parseBoolean(String.valueOf(DBHelper.Zod.getOperDayCloseEvent(requestId, systemSource).get("sign_source"))),
                    "После ответа batm_transactions_agr у события %s должно быть sign_source = true".formatted(systemSource));
        }
    }

    private void awaitOperDayRequest(KafkaTopic topic, String messageId, String operDate) {
        var request = KafkaHelper.await(topic, ZodOperDayRequestMessage.class,
                Described.of("messageId=" + messageId, m -> messageId.equals(m.getMessageId())), Duration.ofSeconds(long_timeout));
        softAssertEquals(request.getOperDate(), operDate, "В запросе %s неверный operDate".formatted(topic));
    }

    private SutpEventsRootMessage awaitSutpEvent(String requestId, String eventName) {
        return KafkaHelper.await(SUTP_EVENTS, SutpEventsRootMessage.class,
                Described.of("referenceId=" + requestId + ", eventName=" + eventName,
                        m -> requestId.equals(m.getReferenceId()) && eventName.equals(m.getEventName())),
                Duration.ofSeconds(long_timeout));
    }

    private void checkSutpEvent(SutpEventsRootMessage event, String operdayDate, String branchCode, String description,
                                String statusDescription) {
        String name = event.getEventName();
        softAssertEquals(event.getStatusCode(), 0, "В событии %s неверный statusCode".formatted(name));
        softAssertEquals(event.getDescription(), description, "В событии %s неверный description".formatted(name));
        softAssertEquals(event.getStatusDescription(), statusDescription, "В событии %s неверный statusDescription".formatted(name));
        softAssertEquals(event.getOperdayDate(), operdayDate, "В событии %s неверный operdayDate".formatted(name));
        softAssertEquals(event.getBranchCode(), branchCode, "В событии %s неверный branchCode".formatted(name));
        softAssertEquals(event.getSystemCode(), BATM_SYSTEM_CODE, "В событии %s неверный systemCode".formatted(name));
        softAssertEquals(event.getSystemName(), BATM_SYSTEM_NAME, "В событии %s неверный systemName".formatted(name));
    }

    private static SutpToBatmRootMessage.SutpToBatmRootMessageBuilder sutpRequest(String eventName, String description, String operdayDate,
                                                                                  String branchCode, String systemCode, String systemName) {
        return SutpToBatmRootMessage.builder()
                .requestId(CommonModelHelper.generateRandomMessageId())
                .eventName(eventName)
                .eventDate(CommonHelper.getCurrentDateInFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"))
                .description(description)
                .operdayDate(operdayDate)
                .branchCode(branchCode)
                .systemCode(systemCode)
                .systemName(systemName);
    }

    /**
     * @return requestId отправленного BATM-SwitchDay
     */
    private static String sendSwitchDay(String operdayDate) {
        var request = sutpRequest("BATM-SwitchDay", "Переключение операционного дня", operdayDate, ALL_BRANCHES, "2093", "СУТП ЗОД")
                .build();
        KafkaHelper.sendMessage(SUTP_TO_BATM, request, false);
        return request.getRequestId();
    }

    private static String originalBankDate() {
        String date = DBHelper.TransAgrSrv.getCurrentBankDate();
        if (date == null || date.isBlank() || "null".equals(date)) {
            throw new IllegalStateException("Не прочитана исходная бизнес-дата batm_transactions_agr_srv: тест не меняет состояние стенда");
        }
        return date;
    }

    /**
     * Загружает рейс клиринга по маске clearing_control (маска B2L + префикс, например 298cto21) за сегодня.
     *
     * @return имя файла: маска + "." + день года (ДДД)
     */
    private String uploadClearingFile(String clearingFile, ZonedDateTime now) {
        B2LMask mask = Arrays.stream(B2LMask.values())
                .filter(m -> clearingFile.startsWith(m.getName()))
                .max(Comparator.comparingInt(m -> m.getName().length()))
                .orElseThrow(() -> new IllegalStateException("Маска clearing_control '%s' не соответствует ни одной маске B2L".formatted(clearingFile)));
        String postfix = clearingFile.substring(mask.getName().length()) + ".%03d".formatted(now.getDayOfYear());
        String fileName = B2LHelper.generateBase2LikeFileName(mask, postfix);
        File file = B2LHelper.generateBase2LikeFile(fileName, Map.of(TERMINAL_TYPE, FL_TO_JSON_M_T));
        s3Service.putObject(IF_BATM_WAY_IN, BATM_OUTPUT, file);
        return fileName;
    }

    private void sendRouteS3PostingsAndAwaitParsed(String branchCode) {
        var msg = BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.generate(
                ThreadLocalRandom.current().nextInt(1, 4), Map.of(ABS_BRANCH, branchCode));
        KafkaHelper.sendMessage(BATM_ACC_ROUTE_S3_IN_BATM_TRANS_AGR_DATA, CommonHelper.serializeToJsonStringIgnoringNullableFields(msg));
        String messageId = msg.getMessageId();
        var result = KafkaHelper.await(BATM_ACC_ROUTE_S3_OUT_BATM_TRANS_AGR_RESULT, BatmAccRouteS3OutBatmTransAgrResultRootMessage.class,
                Described.of("originalMessageId=" + messageId, m -> messageId.equals(m.getOriginalMessageId())),
                Duration.ofSeconds(ROBOT_TIMEOUT_SEC));
        Assert.assertEquals(result.getStatus(), "SUCCESS", "Проводки route_s3 не разобраны (предусловие)");
    }

    /**
     * Выгружает в агрегатор все невыгруженные записи route_s3 за дату: событие ЗОД на каждую пару (филиал, поток).
     */
    private void exportUnsentRouteS3(String operationDate) {
        List<String> failures = new ArrayList<>();
        for (var pair : DBHelper.BatmAccRouteS3.findUnsentBranchStreams(operationDate)) {
            String branchCode = pair.get("branch_code").toString();
            String streamType = pair.get("stream_type").toString();
            var zodMsg = BatmZodOutBatmAccRouteS3EventRootMessageGenerator.generate(Map.of(
                    CSV_FILENAME, BatmZodOutBatmAccRouteS3EventRootMessageGenerator.generateRandomAggregatorCSVFilename(Map.of(
                            STREAM_TYPE, streamType, ABS_BRANCH, branchCode)),
                    STREAM_TYPE, streamType,
                    ABS_BRANCH, branchCode));
            KafkaHelper.sendMessage(BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_EVENT, CommonHelper.serializeToJsonStringIgnoringNullableFields(zodMsg));
            String messageId = zodMsg.getMessageId();
            var result = KafkaHelper.await(BATM_ZOD_IN_BATM_ACC_ROUTE_S3_LOAD_RESULT, BatmZodInBatmAccRouteS3LoadResultRootMessage.class,
                    Described.of("originalMessageId=" + messageId, m -> messageId.equals(m.getOriginalMessageId())), Duration.ofSeconds(orcTimeout));
            if (!"SUCCESS".equals(result.getStatus())) {
                failures.add("филиал %s, поток %s: %s".formatted(branchCode, streamType, result.getStatus()));
            }
        }
        Assert.assertTrue(failures.isEmpty(), "Не выгружены записи route_s3 (предусловие): " + failures);
    }

    private static String routeS3Parameter(BatmZodOutBatmAccRouteS3EventRootMessage event, String key) {
        if (event.getParameters() == null) {
            return null;
        }
        return event.getParameters().stream().filter(p -> key.equals(p.getKey())).map(p -> p.getValue()).findFirst().orElse(null);
    }

    /**
     * @return ожидаемая бизнес-дата после переключения дня: завтра, "yyyy-MM-dd"
     */
    public static String bankDateAfterSwitch(ZonedDateTime now) {
        return Dates.formatter("yyyy-MM-dd").format(now.plusDays(1));
    }
}
