package ru.vtb.selftest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import org.testng.annotations.Test;
import ru.vtb.core.common.JsonMappers;
import ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.BatmClearingOutBatmTransAgrDataRootMessage;
import ru.vtb.core.utils.CommonHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.*;

/**
 * Общие mapper'ы: модели Kafka не падают на новом поле (warning «класс + поле» один раз), сериализация прежняя.
 */
public class JsonMappersTest {

    private static final String MESSAGE_WITH_NEW_FIELDS = """
            {"messageId": "m-1", "newTopLevel": {"a": [1, 2]},
             "transactions": [{"rrn": "111", "amount": 10.5, "newNested": "x"}, {"rrn": "222", "newNested": "y"}]}
            """;

    @Test(groups = {"selftest"}, description = "Новое поле (в корне и во вложенном объекте) пропускается, известные поля заполнены")
    public void unknownFieldsAreSkippedWithWarningOncePerClassAndField() throws Exception {
        List<String> warnings = new ArrayList<>();
        ObjectMapper mapper = JsonMappers.create(warnings::add);

        var message = mapper.readValue(MESSAGE_WITH_NEW_FIELDS, BatmClearingOutBatmTransAgrDataRootMessage.class);
        assertEquals(message.getMessageId(), "m-1");
        assertEquals(message.getTransactions().size(), 2);
        assertEquals(message.getTransactions().get(0).getRrn(), "111");
        assertEquals(message.getTransactions().get(0).getAmount(), Double.valueOf(10.5));
        mapper.readValue(MESSAGE_WITH_NEW_FIELDS, BatmClearingOutBatmTransAgrDataRootMessage.class);

        assertEquals(warnings, List.of(
                "Неизвестное поле 'newTopLevel' в " + BatmClearingOutBatmTransAgrDataRootMessage.class.getName()
                        + " — пропущено (изменился контракт сообщения?)",
                "Неизвестное поле 'newNested' в ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.TransactionsItem"
                        + " — пропущено (изменился контракт сообщения?)"),
                "одно предупреждение на класс + поле, повторный разбор не дублирует");
    }

    @Test(groups = {"selftest"}, description = "CommonHelper и общий mapper разбирают модель с новым полем")
    public void commonHelperUsesLenientMapper() {
        var message = CommonHelper.deserializeJsonToObject(MESSAGE_WITH_NEW_FIELDS, BatmClearingOutBatmTransAgrDataRootMessage.class);
        assertEquals(message.getTransactions().get(1).getRrn(), "222");
    }

    @Test(groups = {"selftest"}, description = "Сериализация как у прежнего new ObjectMapper(): ALWAYS и NON_NULL, с отступами")
    public void serializationUnchanged() throws Exception {
        var message = new BatmClearingOutBatmTransAgrDataRootMessage();
        message.setMessageId("m-1");
        String oldAlways = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS)
                .writerWithDefaultPrettyPrinter().writeValueAsString(message);
        String oldNonNull = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL)
                .writerWithDefaultPrettyPrinter().writeValueAsString(message);
        assertEquals(CommonHelper.serializeToJsonString(message), oldAlways);
        assertEquals(CommonHelper.serializeToJsonStringIgnoringNullableFields(message), oldNonNull);
        assertNotEquals(oldAlways, oldNonNull);
    }

    @Test(groups = {"selftest"}, description = "Один экземпляр на mapper; XML — как прежний new XmlMapper()")
    public void singleInstancesAndXml() throws Exception {
        assertSame(JsonMappers.JSON, JsonMappers.JSON);
        String json = "{\"a\":{\"b\":\"1\"}}";
        assertEquals(CommonHelper.convertJsonToXml(json),
                new XmlMapper().writeValueAsString(new ObjectMapper().readTree(json))
                        .replace("<ObjectNode>", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>").replace("</ObjectNode>", ""));
        assertEquals(CommonHelper.deserializeXmlToObject("<m><k>v</k></m>", Map.class), Map.of("k", "v"));
    }
}
