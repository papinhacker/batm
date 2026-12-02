package ru.vtb.api.tests.batm_zod;

import java.time.ZonedDateTime;
import ru.vtb.core.utils.Dates;
import io.qameta.allure.TmsLink;
import io.restassured.path.json.JsonPath;
import org.testng.annotations.Ignore;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.core.models.common.CommonModelHelper;
import ru.vtb.core.models.kafka.batm_zod_in_batm_acc_route_s3_load_result.BatmZodInBatmAccRouteS3LoadResultRootMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.BatmZodOutBatmAccRouteS3EventRootMessage;
import ru.vtb.core.models.kafka.sutp_events.SutpEventsRootMessage;
import ru.vtb.core.models.kafka.sutp_to_batm.SutpToBatmRootMessage;
import ru.vtb.core.models.kafka.sutp_to_batm.generators.SutpToBatmRootMessageGenerator;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.KafkaHelper;

import ru.vtb.api.common.utils.KafkaConditions;
import java.time.Duration;

import static ru.vtb.core.data.static_data.KafkaTopic.*;

public class BatmZodTests extends BaseAPIState {

    // НЕРАБОЧИЙ: два сообщения SUTP_EVENTS по одному requestId должны различаться статусом, а тест ищет оба
    // только по requestId и полагается на удаление найденного сообщения из хранилища (см. docs/kafka-design.md)
    @Ignore
    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка обработки сообщения о выгрузке в Агрегатор")
    @TmsLink("BATM-257")
    public void testBATM257() {
        var sutpToBatmMsg = SutpToBatmRootMessageGenerator.generate();
        KafkaHelper.sendMessage(SUTP_TO_BATM, sutpToBatmMsg, false);
        String transparentId = sutpToBatmMsg.getRequestId();

        var sutpEventsMsg1 = (SutpEventsRootMessage)
                KafkaHelper.getLastRecord(SUTP_EVENTS, transparentId, long_timeout);

        var routeS3EventMsg = (BatmZodOutBatmAccRouteS3EventRootMessage)
                KafkaHelper.getLastRecord(BATM_ZOD_OUT_BATM_ACC_ROUTE_S3_EVENT, transparentId, long_timeout);
        softAssertNull(routeS3EventMsg.getEventDate(), "err1");

        var routeS3LoadResultMsg = (BatmZodInBatmAccRouteS3LoadResultRootMessage)
                KafkaHelper.getLastRecord(BATM_ZOD_IN_BATM_ACC_ROUTE_S3_LOAD_RESULT, transparentId, orcTimeout);

        var sutpEventsMsg2 = (SutpEventsRootMessage)
                KafkaHelper.getLastRecord(SUTP_EVENTS, transparentId, long_timeout);

        var dbData = DBHelper.Zod.getSutpRequestData(transparentId);
        softAssertEquals(
                dbData.get("status").toString(),
                "SUCCESS",
                "error"
        );

        softAssertAll();
    }

    @Test(groups = {Groups.BATM_ZOD, Groups.SERIAL}, description = "Проверка успешного ЗОД в batm_transactions_agr")
    @TmsLink("BATM-351")
    public void testBATM351() {
        // общее состояние стенда (бизнес-дата) — исходное значение восстанавливается в finally; тест в группе serial.
        // Восстановление откатывает и переключение даты, сделанное сервисом по BATM-SwitchDay.
        String originalBankDate = DBHelper.TransAgrSrv.getCurrentBankDate();
        if (originalBankDate == null || originalBankDate.isBlank() || "null".equals(originalBankDate)) {
            throw new IllegalStateException("Не прочитана исходная бизнес-дата batm_transactions_agr_srv: тест не меняет состояние стенда");
        }
        try {
            String currDay = CommonHelper.getCurrentDateInFormat("yyyy-MM-dd");
            DBHelper.TransAgrSrv.setCurrentBankDate(currDay);
            var sutpToBatmMsg = SutpToBatmRootMessage.builder()
                    .requestId(CommonModelHelper.generateRandomMessageId())
                    .eventName("BATM-SwitchDay")
                    .eventDate(CommonHelper.getCurrentDateInFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"))
                    .description("Переключение операционного дня")
                    .operdayDate(currDay)
                    .branchCode("00000")
                    .systemCode("2093")
                    .systemName("СУТП ЗОД")
                    .build();
            KafkaHelper.sendMessage(SUTP_TO_BATM, sutpToBatmMsg, false);
            String transparentId = sutpToBatmMsg.getRequestId();

            KafkaHelper.awaitRaw(BATM_ZOD_OUT_BATM_TRANS_AGR_ZOD, KafkaConditions.containsAll(transparentId), Duration.ofSeconds(long_timeout));

            softAssertEquals(
                    DBHelper.TransAgrSrv.getCurrentBankDate(),
                    bankDateAfterSwitch(Dates.now()),
                    "error");

            softAssertEquals(
                    JsonPath.from(KafkaHelper.awaitRaw(BATM_ZOD_IN_BATM_TRANS_AGR_ZOD_RESULT, KafkaConditions.containsAll(transparentId), Duration.ofSeconds(timeout))).getString("statusLoad"),
                    "SUCCESS",
                    "error2");

            softAssertEquals(
                    DBHelper.Zod.getSutpRequestData(transparentId).get("status").toString(),
                    "SUCCESS",
                    "err3");

            softAssertAll();
        } finally {
            DBHelper.TransAgrSrv.setCurrentBankDate(originalBankDate);
        }
    }

    /**
     * @return ожидаемая бизнес-дата после переключения дня: завтра, "yyyy-MM-dd"
     */
    public static String bankDateAfterSwitch(ZonedDateTime now) {
        return Dates.formatter("yyyy-MM-dd").format(now.plusDays(1));
    }
}
