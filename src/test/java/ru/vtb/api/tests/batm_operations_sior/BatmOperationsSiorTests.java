package ru.vtb.api.tests.batm_operations_sior;

import io.qameta.allure.TmsLink;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.core.models.kafka.batm_acc_route_pp_in_batm_oper_sior_pp_data.BatmAccRoutePpInBatmOperSiorPpDataRootJson;
import ru.vtb.core.models.kafka.batm_acc_route_pp_in_batm_oper_sior_pp_data.generators.BatmAccRoutePpInBatmOperSiorPpDataMessageGenerator;
import ru.vtb.core.models.kafka.batm_acc_route_pp_in_batm_oper_sior_pp_result.BatmAccRoutePpInBatmOperSiorPpResultRootJson;
import ru.vtb.core.models.kafka.batm_in_siorus_instruction.BatmInSiorusInstructionRootMessage;
import ru.vtb.core.models.kafka.batm_in_siorus_instruction.generators.BatmInSiorusInstructionMessageGenerator;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.KafkaHelper;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import ru.vtb.core.utils.kafka.Described;
import ru.vtb.core.models.kafka.batm_out_siorus_instruction.BatmOutSiorusInstructionRootMessage;

import static ru.vtb.core.data.static_data.KafkaTopic.*;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;

public class BatmOperationsSiorTests extends BaseAPIState {

    private static final String DEBTOR_SHORTAGE_REGISTER = "60323_ProchDebitor_NedostachaUS";
    private static final String CREDITOR_SURPLUS_REGISTER = "60322_ProchCreditor_IzlischekUS";

    @Test(groups = {Groups.BATM_OPERATIONS_SIOR}, description = "Проверка  обработки успешного сообщения об операции от Сиорус")
    @TmsLink("BATM-416")
    public void testBATM416() {
        processSuccessfully(BatmInSiorusInstructionMessageGenerator.generate());
        softAssertAll();
    }

    @Test(groups = {Groups.BATM_OPERATIONS_SIOR}, description = "Проверка  обработки неуспешного сообщения об операции от Сиорус")
    @TmsLink("BATM-417")
    public void testBATM417() {
        var incomingJson = BatmInSiorusInstructionMessageGenerator.generate();
        // регистра отправителя нет в ПП Кассе — она отклоняет операцию
        incomingJson.setDebitProductRegId(UUID.randomUUID().toString());
        String msgId = incomingJson.getMessageId();
        var accepted = acceptAndRoute(incomingJson);

        var ppResult = KafkaHelper.await(BATM_ACC_ROUTE_PP_OUT_BATM_OPER_SIOR_PP_RESULT, BatmAccRoutePpInBatmOperSiorPpResultRootJson.class,
                Described.of("transactionId=" + accepted.transId() + ", status=ERROR",
                        m -> accepted.transId().equals(m.getTransactionId()) && "ERROR".equals(m.getStatus())),
                Duration.ofSeconds(long_timeout));
        softAssertEquals(ppResult.getErrorSource(), "PPKS", "Неверный источник ошибки в ответе route_pp");

        checkFinalStatus(msgId, accepted, "Error");
        var operData = DBHelper.OperSior.getOperationData(msgId);
        softAssertEquals(operData.get("error_source"), "PPKS",
                "Поле 'error_source' имеет неверное значение в таблице 'operation'");
        softAssertEquals(operData.get("error_description"), ppResult.getErrorDescription(),
                "Поле 'error_description' имеет неверное значение в таблице 'operation'");

        var siorusResp = awaitSiorusResponse(accepted.transId());
        softAssertEquals(siorusResp.getSendingStatus(), false, "Неверный sendingStatus в ответе для СИОРУС");
        softAssertEquals(siorusResp.getErrorMsg(), "ПП Касса:" + ppResult.getErrorDescription(),
                "Неверный errorMsg в ответе для СИОРУС");

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_OPERATIONS_SIOR}, description = "Проверка  обработки успешного сообщения о корректирующей операции от Сиорус")
    @TmsLink("BATM-476")
    public void testBATM476() {
        var direct = BatmInSiorusInstructionMessageGenerator.generate();
        String directTransId = processSuccessfully(direct);
        var directOperData = DBHelper.OperSior.getOperationData(direct.getMessageId());

        var storno = BatmInSiorusInstructionMessageGenerator.generate();
        storno.setEventType("storno");
        storno.setVkusCode("2213.0016.0024");
        storno.setTbiCode("2213.0040");
        storno.setDirectionDt("Increase");
        storno.setDirectionKt("Increase");
        storno.setDebitProductRegId(direct.getCreditProductRegId());
        storno.setRegisterTypeDt(DEBTOR_SHORTAGE_REGISTER);
        storno.setCreditProductRegId(DBHelper.OperSior.getValidCreditProductRegId(CREDITOR_SURPLUS_REGISTER));
        storno.setRegisterTypeKt(CREDITOR_SURPLUS_REGISTER);
        storno.setStornoTransactionId(directTransId);
        storno.setValueDate(directOperData.get("operation_day").toString());
        acceptAndRoute(storno);

        // TODO итоговые статусы сторно (ответ route_pp, financial_*, ответ СИОРУС) — после ответа пользователя
        softAssertAll();
    }

    /**
     * Шаги 1–3 кейса: операция принята (operation = входящему сообщению), в route_pp ушли данные операции.
     */
    private Accepted acceptAndRoute(BatmInSiorusInstructionRootMessage incomingJson) {
        String msgId = incomingJson.getMessageId();
        KafkaHelper.sendMessage(BATM_IN_SIORUS_INSTRUCTION, CommonHelper.serializeToJsonString(incomingJson));

        var operData = DBHelper.OperSior.getOperationData(msgId);
        var aggregatedData = BatmInSiorusInstructionMessageGenerator.generate(operData);
        softAssertEquals(incomingJson.toJson().replaceFirst("T\\d{2}:\\d{2}:\\d{2}\\.\\d+", ""),
                aggregatedData.toJson().replaceFirst("\\W\\d{2}:\\d{2}:\\d{2}\\.\\d+", ""),
                "Переданные данные неверно записались в БД сервиса");
        var finInsData = DBHelper.OperSior.getFinancialInstructionData(msgId);
        softAssertEquals(finInsData.get("status").toString(),
                "Processing",
                "В таблицу 'financial_instruction' записался неверный статус операции");
        var finTranData = DBHelper.OperSior.getFinancialTransactionData(msgId);
        softAssertEquals(finTranData.get("status").toString(),
                "Accepted",
                "В таблицу 'financial_transaction' записался неверный статус операции");

        String transId = finTranData.get("id").toString();
        var kafkaResp = KafkaHelper.await(BATM_ACC_ROUTE_PP_IN_BATM_OPER_SIOR_PP_DATA, BatmAccRoutePpInBatmOperSiorPpDataRootJson.class,
                Described.of("transactionId=" + transId, m -> transId.equals(m.getTransactionId())),
                Duration.ofSeconds(long_timeout));
        var expectedKafkaResp = BatmAccRoutePpInBatmOperSiorPpDataMessageGenerator.generate(incomingJson);
        softCheck("Сервис неврно обработал операцию",
                () -> assertThatJson(kafkaResp.toJson()).whenIgnoringPaths("transactionId", "description", "productInstrId")
                        .isEqualTo(expectedKafkaResp.toJson()));
        return new Accepted(transId, finInsData, finTranData);
    }

    /**
     * Сценарий BATM-416: операция проведена ПП Кассой и ГП, financial_* — Executed, СИОРУС получил успешный ответ.
     *
     * @return id финансовой транзакции операции
     */
    private String processSuccessfully(BatmInSiorusInstructionRootMessage incomingJson) {
        var accepted = acceptAndRoute(incomingJson);
        String transId = accepted.transId();

        awaitPpResult(transId, "SUCCESS_PP", long_timeout);
        awaitPpResult(transId, "SUCCESS_GP", orcTimeout);

        checkFinalStatus(incomingJson.getMessageId(), accepted, "Executed");

        var siorusResp = awaitSiorusResponse(transId);
        softAssertEquals(siorusResp.getSendingStatus(), true, "Неверный sendingStatus в ответе для СИОРУС");
        return transId;
    }

    private void awaitPpResult(String transId, String status, long timeoutSec) {
        KafkaHelper.await(BATM_ACC_ROUTE_PP_OUT_BATM_OPER_SIOR_PP_RESULT, BatmAccRoutePpInBatmOperSiorPpResultRootJson.class,
                Described.of("transactionId=" + transId + ", status=" + status,
                        m -> transId.equals(m.getTransactionId()) && status.equals(m.getStatus())),
                Duration.ofSeconds(timeoutSec));
    }

    /**
     * financial_transaction и financial_instruction дошли до статуса status, updated изменился, sent_to_dp = true.
     */
    private void checkFinalStatus(String msgId, Accepted accepted, String status) {
        var newFinTranData = DBHelper.OperSior.awaitFinancialTransactionStatus(msgId, status, timeout);
        softAssertNotEquals(
                newFinTranData.get("updated").toString(),
                accepted.finTranData().get("updated").toString(),
                "Сервис не обновил последнее время обновления операции в 'financial_transaction'");
        softAssertTrue(Boolean.parseBoolean(newFinTranData.get("sent_to_dp").toString()),
                "В 'financial_transaction' записался неверный признак sent_to_dp");

        var newFinInsData = DBHelper.OperSior.awaitFinancialInstructionStatus(msgId, status, timeout);
        softAssertNotEquals(
                newFinInsData.get("updated").toString(),
                accepted.finInsData().get("updated").toString(),
                "Сервис не обновил последнее время обновления операции в 'financial_instruction'");
        softAssertTrue(Boolean.parseBoolean(newFinInsData.get("sent_to_dp").toString()),
                "В 'financial_instruction' записался неверный признак sent_to_dp");
    }

    private BatmOutSiorusInstructionRootMessage awaitSiorusResponse(String transId) {
        return KafkaHelper.await(BATM_OUT_SIORUS_INSTRUCTION, BatmOutSiorusInstructionRootMessage.class,
                Described.of("transactionId=" + transId, m -> transId.equals(m.getTransactionId())), Duration.ofSeconds(timeout));
    }

    /**
     * Операция принята сервисом: id финансовой транзакции и состояние financial_* сразу после приёма.
     */
    private record Accepted(String transId, Map<String, Object> finInsData, Map<String, Object> finTranData) {
    }
}
