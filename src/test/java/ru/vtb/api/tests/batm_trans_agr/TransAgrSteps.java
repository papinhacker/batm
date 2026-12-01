package ru.vtb.api.tests.batm_trans_agr;

import io.restassured.path.json.JsonPath;
import ru.vtb.api.common.utils.DbRowComparison;
import ru.vtb.api.common.utils.KafkaConditions;
import ru.vtb.api.state.BaseAPIState;
import ru.vtb.core.data.static_data.SemiTransaction;
import ru.vtb.core.data.static_data.dto.TransactionDto;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.BatmAccRouteS3InBatmTransAgrDataRootMessage;
import ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.BatmClearingOutBatmTransAgrDataRootMessage;
import ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.TransactionsItem;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;
import ru.vtb.core.utils.KafkaHelper;
import ru.vtb.core.utils.UfxHelper;
import ru.vtb.core.utils.kafka.Described;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.vtb.core.data.static_data.KafkaTopic.*;

/**
 * Общие шаги тестов batm-transactions-agr. Без {@code @Test}: наследники не получают чужих тестов,
 * поэтому при выборе по группам каждый тест выполняется один раз.
 */
public abstract class TransAgrSteps extends BaseAPIState {

    protected void testTransAgrToAggregator(String b2lFilename, List<TransactionDto> trans) {
        var incomingJson = UfxHelper.generateJSONUfxModelsBasedOnBase2LikeTransactions(trans, b2lFilename);
        KafkaHelper.sendMessage(BATM_CLEARING_OUT_BATM_TRANS_AGR_DATA, CommonHelper.serializeToJsonStringIgnoringNullableFields(incomingJson));
        checkClearingData(incomingJson);

        var randomTrans = CommonHelper.getRandomFromList(incomingJson.getTransactions());
        String aggregationKey = randomTrans.getRrn() + randomTrans.getAuthCode();
        var step3resp = KafkaHelper.await(BATM_ACC_ROUTE_IN_BATM_TRANS_S3_DATA, BatmAccRouteS3InBatmTransAgrDataRootMessage.class,
                Described.of("transactions[].aggregationId содержит " + aggregationKey,
                        m -> m.getTransactions() != null && m.getTransactions().stream()
                                .anyMatch(t -> t.getAggregationId() != null && t.getAggregationId().contains(aggregationKey))),
                Duration.ofSeconds(long_timeout));

        checkSemiTransactions(incomingJson, step3resp);
        CommonHelper.waitForValueChangeAndGet(() ->
                DBHelper.TransAgr.getTransactionsMetaData(incomingJson.getMessageId()), orcTimeout);

        String respJson = KafkaHelper.awaitRaw(BATM_ACC_ROUTE_OUT_BATM_TRANS_S3_RESULT,
                KafkaConditions.containsAll(step3resp.getMessageId()), Duration.ofSeconds(long_timeout));
        softAssertEquals(JsonPath.from(respJson).getString("body.status"), "SUCCESS",
                "Сервис BATM-ACC-ROUTE-S3 вернул неверный статус о получении полупроводок");

        softAssertAll();
    }

    private void checkClearingData(BatmClearingOutBatmTransAgrDataRootMessage expectedOriginal) {
        List<Map<String, Object>> fromDB = DBHelper.TransAgr.getTransactionsData(expectedOriginal.getMessageId());
        List<Map<String, Object>> expected = new ArrayList<>();
        for (TransactionsItem body : expectedOriginal.getTransactions()) {
            Map<String, Object> buff = new LinkedHashMap<>();
            //todo определиться с проверяемыми данными по новым контрактам
            buff.put("trans_date", CommonHelper.parseDateFromPatternToAnotherPattern(
                    "yyyy-MM-dd'T'HH:mm:ss",
                    "yyyy-MM-dd HH:mm:ss.S",
                    body.getTransDate()));
            buff.put("trans_type", body.getTransType());
            buff.put("bank_product_type", body.getBankProductType());
            buff.put("arn", body.getArn());
            buff.put("name_file_clearing", body.getNameFile());
            buff.put("auth_code", body.getAuthCode());
//            buff.put("sic", body.getSic());
            buff.put("rrn", body.getRrn());
//            buff.put("trn", body.getTrn());
//            buff.put("card_number", body.getCardNumber());
            buff.put("atm_id", body.getAtmId());
            buff.put("amount", body.getAmount());
            buff.put("currency", body.getCurrency());
            buff.put("amount_fee", String.format(Locale.US, "%.2f", body.getAmountFee()));
//            buff.put("atm_migration", body.getAtmMigration());
            expected.add(buff);
        }
        Comparator<Map<String, Object>> comp = Comparator.comparing((Map<String, Object> m) -> m.get("rrn").toString()).thenComparing(m -> m.get("trans_type").toString());
        fromDB.sort(comp);
        expected.sort(comp);

        // по значениям: только ожидаемые колонки (sic, trn, card_number, atm_migration не проверяются — см. закомментированные
        // строки выше), суммы — как числа; раньше сравнивался toString() всех 15 колонок с 11 ожидаемыми
        Set<String> columns = expected.isEmpty() ? Set.of() : expected.get(0).keySet();
        Set<String> amounts = Set.of("amount", "amount_fee");
        var actualValues = DbRowComparison.normalize(fromDB, columns, amounts);
        var expectedValues = DbRowComparison.normalize(expected, columns, amounts);
        softCheck("Данные транзакций неверно записались в таблицу 'clearing_data'",
                () -> assertThat(actualValues).usingRecursiveComparison()
                        .withComparatorForType(DbRowComparison.AMOUNT_COMPARATOR, BigDecimal.class)
                        .isEqualTo(expectedValues));
    }

    private void checkSemiTransactions(BatmClearingOutBatmTransAgrDataRootMessage expected, BatmAccRouteS3InBatmTransAgrDataRootMessage actual) {
        List<SemiTransaction> expectedBuff = SemiTransaction.generateSemiTransactions(expected);
        List<SemiTransaction> actualBuff = SemiTransaction.generateSemiTransactions(actual);

        softAssertEquals(actualBuff, expectedBuff, "Транс агр сформировал неверные полупроводки для агрегатора");
    }
}
