package ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.generators;

import org.apache.commons.lang3.RandomStringUtils;
import ru.vtb.core.data.static_data.MapsKeysConstants;
import ru.vtb.core.models.common.CommonModelHelper;
import ru.vtb.core.models.kafka.batm_acc_route_s3_in_batm_trans_agr_data.generator.BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.BatmZodOutBatmAccRouteS3EventRootMessage;
import ru.vtb.core.models.kafka.batm_zod_out_batm_acc_route_s3_event.ParametersItem;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.DBHelper;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BatmZodOutBatmAccRouteS3EventRootMessageGenerator {

    private static final String bankingDate = DBHelper.TransAgr.getCurrentBankDate();
    /** Как в примере кейса BATM-306: 2025-02-04T11:30:48.263179876Z */
    private static final DateTimeFormatter EVENT_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSSS'Z'");
    /** BATMWATRN_<поток>_<филиал>_<yyyyMMdd>_<сессия>_<номер>.csv, как BATMWATRN_1_00000_20250204_5_2.csv в кейсе BATM-306 */
    private static final Pattern FILENAME = Pattern.compile("^BATMWATRN_\\d+_\\d+_\\d{8}_(\\d+)_\\d+\\.csv$");

    public static BatmZodOutBatmAccRouteS3EventRootMessage generate(Map<String, String> fields) {
        String csvFilename = fields.getOrDefault(MapsKeysConstants.CSV_FILENAME, generateRandomAggregatorCSVFilename(Map.of()));
        String streamType = fields.getOrDefault(MapsKeysConstants.STREAM_TYPE, Integer.toString(BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType()));
        String branchCode = fields.getOrDefault(MapsKeysConstants.ABS_BRANCH, DBHelper.Devices.getRandomFullAbsBranchCode());

        return BatmZodOutBatmAccRouteS3EventRootMessage.builder()
                .messageId(CommonModelHelper.generateRandomMessageId())
                .eventName("BATM-AggLoad")
                .eventDate(ZonedDateTime.now(ZoneOffset.UTC).format(EVENT_DATE))
                .sessionNumber(sessionNumberOf(csvFilename))
                .description("Выгрузка в агрегатор")
                .operdayDate(bankingDate)
                .systemCode("2213")
                .systemName("Бэк-Офис Ус и АДМ")
                .branchCode(branchCode)
                .parameters(List.of(
                        ParametersItem.builder()
                                .key("fileName")
                                .value(csvFilename)
                                .build(),
                        ParametersItem.builder()
                                .key("flowType")
                                .value(streamType)
                                .build(),
                        ParametersItem.builder()
                                .key("bankingDate")
                                .value(bankingDate)
                                .build()))
                .build();
    }

    public static String generateRandomAggregatorCSVFilename(Map<String, String> fields) {
        String branchCode = fields.getOrDefault(MapsKeysConstants.ABS_BRANCH, DBHelper.Devices.getRandomFullAbsBranchCode());
        String streamType = fields.getOrDefault(MapsKeysConstants.STREAM_TYPE, Integer.toString(BatmAccRouteS3InBatmTransAgrDataRootMessageGenerator.getRandomStreamType()));
        String date = CommonHelper.parseDateFromPatternToAnotherPattern("yyyy-MM-dd", "yyyyMMdd", bankingDate);
        // номер — 6 цифр, чтобы имя файла не совпало с выгруженным ранее (повтор имени — сценарий BATM-307)
        return "BATMWATRN_%s_%s_%s_%d_%s.csv"
                .formatted(streamType, branchCode, date, ThreadLocalRandom.current().nextInt(1, 100),
                        RandomStringUtils.insecure().nextNumeric(6));
    }

    private static String sessionNumberOf(String csvFilename) {
        Matcher matcher = FILENAME.matcher(csvFilename);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Имя файла '%s' не по шаблону BATMWATRN_<поток>_<филиал>_<дата>_<сессия>_<номер>.csv"
                    .formatted(csvFilename));
        }
        return matcher.group(1);
    }
}
