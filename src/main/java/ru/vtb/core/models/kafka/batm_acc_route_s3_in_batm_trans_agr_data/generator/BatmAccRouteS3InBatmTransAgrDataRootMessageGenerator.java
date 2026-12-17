package ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.generator;

import org.apache.commons.lang3.RandomStringUtils;
import ru.vtb.core.data.static_data.MapsKeysConstants;
import ru.vtb.core.models.common.CommonModelHelper;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.BatmAccRouteS3InBatmTransAgrDataRootMessage;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.TransactionsItem;
import ru.vtb.core.utils.DBHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Проводки как в примере кейса BATM-303: парами с общим aggregationId — поток 1 (счёт 20208) и поток 2
 * (30233 для взноса, 30232 для выдачи и сторно выдачи).
 */
public class BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator {

    /** glCode взноса */
    public static final String GL_CASH_IN = "Y1ATWC";
    /** glCode выдачи */
    public static final String GL_CASH_OUT = "A1ATXC";
    /** glCode сторно выдачи */
    public static final String GL_REVERSAL = "a1ATXC";
    private static final List<String> GL_CODES = List.of(GL_CASH_IN, GL_CASH_OUT, GL_REVERSAL);

    private static final String DEB = "W4_VTB_DEB";
    private static final String CRD = "W4_VTB_CRD";

    private static final String bankingDate = DBHelper.TransAgr.getCurrentBankDate();

    /**
     * @param pairs число пар проводок (в сообщении 2 * pairs проводок)
     */
    public static BatmAccRouteS3InBatmTransAgrDataRootMessage generate(int... pairs) {
        return generate(pairs.length > 0 ? pairs[0] : 1, Map.of());
    }

    /**
     * @param pairs  число пар проводок (в сообщении 2 * pairs проводок)
     * @param fields {@link MapsKeysConstants#ABS_BRANCH} — филиал всех проводок (по умолчанию случайный на пару),
     *               {@link MapsKeysConstants#GL_CODE} — вид всех пар (по умолчанию случайный на пару)
     */
    public static BatmAccRouteS3InBatmTransAgrDataRootMessage generate(int pairs, Map<String, Object> fields) {
        List<TransactionsItem> bodies = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            bodies.addAll(generatePair(fields));
        }
        return new BatmAccRouteS3InBatmTransAgrDataRootMessage(CommonModelHelper.generateRandomMessageId(), bodies);
    }

    private static List<TransactionsItem> generatePair(Map<String, Object> fields) {
        String glCode = (String) fields.getOrDefault(MapsKeysConstants.GL_CODE,
                GL_CODES.get(ThreadLocalRandom.current().nextInt(GL_CODES.size())));
        String branchCode = (String) fields.getOrDefault(MapsKeysConstants.ABS_BRANCH, DBHelper.Devices.getRandomFullAbsBranchCode());

        boolean cashIn = switch (glCode) {
            case GL_CASH_IN -> true;
            case GL_CASH_OUT, GL_REVERSAL -> false;
            default -> throw new IllegalArgumentException("Неизвестный glCode проводки: " + glCode);
        };
        String aggregationId = "BATM_%s_%s".formatted(GL_REVERSAL.equals(glCode) ? "R" : "P", RandomStringUtils.insecure().nextNumeric(18));
        // поток 1 по примеру: взнос и сторно — DEB, выдача — CRD; поток 2 — противоположная сторона
        String stream1Cbo = GL_CASH_OUT.equals(glCode) ? CRD : DEB;
        String stream2Cbo = DEB.equals(stream1Cbo) ? CRD : DEB;
        String stream2Account = (cashIn ? "30233810" : "30232810") + RandomStringUtils.insecure().nextNumeric(12);

        String atmId = "AT" + RandomStringUtils.insecure().nextNumeric(6);
        double amount = Double.parseDouble(String.format(Locale.US, "%.2f", ThreadLocalRandom.current().nextDouble(1, 20000)));
        return List.of(
                item(atmId, glCode, aggregationId, 1, "20208810" + RandomStringUtils.insecure().nextNumeric(12), stream1Cbo, branchCode, amount),
                item(atmId, glCode, aggregationId, 2, stream2Account, stream2Cbo, branchCode, amount));
    }

    private static TransactionsItem item(String atmId, String glCode, String aggregationId, int streamType, String account,
                                         String cbo, String branchCode, double amount) {
        return TransactionsItem.builder()
                .atmId(atmId)
                .glCode(glCode)
                .aggregationId(aggregationId)
                .streamType(streamType)
                .account(account)
                .operationCodeType(cbo)
                .operationDay(bankingDate)
                .branchCode(branchCode)
                .currency("RUB")
                .amount(amount)
                .build();
    }

    public static int getRandomStreamType() {
        return ThreadLocalRandom.current().nextInt(1, 3);
    }
}
