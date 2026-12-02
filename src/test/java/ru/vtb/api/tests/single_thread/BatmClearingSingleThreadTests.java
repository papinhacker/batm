package ru.vtb.api.tests.single_thread;

import java.time.ZonedDateTime;
import ru.vtb.core.utils.Dates;
import io.qameta.allure.TmsLink;
import org.testng.Assert;
import org.testng.annotations.Ignore;
import org.testng.annotations.Test;
import ru.vtb.core.common.Groups;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.KafkaHelper;

import java.util.Map;

import static ru.vtb.core.data.static_data.KafkaTopic.SUTP_EVENTS;

public class BatmClearingSingleThreadTests extends BaseAPIState {

    // НЕРАБОЧИЙ: сообщение SUTP_EVENTS ищется только по банковской дате — поле, идентифицирующее
    // сообщение этого теста, не определено (см. docs/kafka-design.md)
    @Ignore
    @Test(groups = {Groups.BATM_CLEARING, Groups.SERIAL}, description = "Проверка автоматической отправки уведомления в СУТП")
    @TmsLink("BATM-283")
    public void testBATM283() {
        // общее состояние стенда (zod_management) — исходные значения восстанавливаются в finally; тест в группе serial
        Map<String, Object> original = DBHelper.Clearing.getZodManagement();
        try {
            ZonedDateTime now = Dates.now();
            String currentDateMinusOneDay = sendingMessageZodYesterday(now);
            DBHelper.Clearing.updateSendingMessageZodDate(currentDateMinusOneDay);
            String currentTimePlusOneMinute = timeStartIn10Seconds(now); //локальное время сервиса по Гринвичу
            DBHelper.Clearing.updateTimeStartInManagementZod(currentTimePlusOneMinute);

            String currentDate = CommonHelper.getCurrentDateInFormat("yyyy-MM-dd");
            KafkaHelper.getLastRecord(SUTP_EVENTS, DBHelper.TransAgr.getCurrentBankDate(), 220);

            Assert.assertEquals(
                    CommonHelper.parseDateFromPatternToAnotherPattern(
                            "yyyy-MM-dd HH:mm:ss.SSS",
                            "yyyy-MM-dd",
                            DBHelper.Clearing.getSendingMessageZodDate()),
                    currentDate,
                    "В поле 'sending_message_zod' таблицы 'zod_management' записалась неверная дата");
        } finally {
            DBHelper.Clearing.restoreZodManagement(original.get("sending_message_zod"), original.get("time_start"));
        }
    }

    /**
     * @return sending_message_zod = вчера (сейчас - 1 день), "yyyy-MM-dd HH:mm:ss.SSS"
     */
    public static String sendingMessageZodYesterday(ZonedDateTime now) {
        return Dates.formatter("yyyy-MM-dd HH:mm:ss.SSS").format(now.minusDays(1));
    }

    /**
     * @return time_start = сейчас - 3 часа + 10 секунд, "HH:mm:ss". Сдвиг -3 часа — как было (локальное время сервиса
     * по Гринвичу); часы и секунды отнимаются по шкале времени (как в joda DateTime), а не по показаниям часов
     */
    public static String timeStartIn10Seconds(ZonedDateTime now) {
        return Dates.formatter("HH:mm:ss").format(now.minusHours(3).plusSeconds(10));
    }
}
