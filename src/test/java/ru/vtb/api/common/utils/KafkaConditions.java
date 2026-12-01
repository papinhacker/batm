package ru.vtb.api.common.utils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.vtb.core.data.static_data.dto.TransactionDto;
import ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.BatmClearingOutBatmTransAgrDataRootMessage;
import ru.vtb.core.models.kafka.batm_clearing_out_batm_trans_data.TransactionsItem;
import ru.vtb.core.common.JsonMappers;
import ru.vtb.core.utils.CommonHelper;
import ru.vtb.core.utils.UfxHelper;
import ru.vtb.core.utils.kafka.Described;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Условия поиска сообщений Kafka, общие для тестов (docs/kafka-design.md, раздел 7).
 */
public final class KafkaConditions {

    /** Общий mapper: новое поле в сообщении клиринга — warning, а не «не сообщение клиринга» */
    private static final ObjectMapper MAPPER = JsonMappers.JSON;

    private KafkaConditions() {
    }

    /**
     * Прежнее условие старых методов KafkaHelper: текст сообщения содержит все подстроки. Для raw-топиков без модели.
     */
    public static Described<String> containsAll(String... parts) {
        List<String> expected = List.of(parts);
        return Described.of("содержит " + expected, value -> expected.stream().allMatch(value::contains));
    }

    /**
     * @return rrn транзакций, которые попадут в JSON клиринга по файлу (та же конвертация, что делает тест: UfxHelper)
     */
    public static Set<String> rrnsOfUfx(File b2lFile) {
        return rrnsOf(CommonHelper.deserializeJsonToObject(UfxHelper.generateJsonUfxFileFromBase2Like(b2lFile),
                BatmClearingOutBatmTransAgrDataRootMessage.class));
    }

    public static Set<String> rrnsOf(BatmClearingOutBatmTransAgrDataRootMessage message) {
        return message.getTransactions().stream().map(TransactionsItem::getRrn).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * @return rrn всех транзакций файла B2L (в том числе тех, что не должны попасть в JSON)
     */
    public static Set<String> rrnsOfTransactions(Collection<TransactionDto> transactions) {
        return transactions.stream().map(TransactionDto::getRetrievalReferenceNumber).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Сообщение клиринга (batm_clearing-out-batm_trans_agr-data), в котором есть транзакция с одним из rrn.
     */
    public static Described<BatmClearingOutBatmTransAgrDataRootMessage> clearingWithAnyRrn(Set<String> rrns) {
        requireNotEmpty(rrns);
        return Described.of("transactions[].rrn ∈ " + preview(rrns),
                message -> message.getTransactions() != null && message.getTransactions().stream()
                        .anyMatch(t -> t.getRrn() != null && rrns.contains(t.getRrn())));
    }

    /**
     * То же для проверки по тексту (assertNoMessage): сообщение, которое не разбирается как сообщение клиринга, не подходит.
     */
    public static Described<String> rawClearingWithAnyRrn(Set<String> rrns) {
        Described<BatmClearingOutBatmTransAgrDataRootMessage> typed = clearingWithAnyRrn(rrns);
        return Described.of(typed.toString(), value -> {
            BatmClearingOutBatmTransAgrDataRootMessage message;
            try {
                message = MAPPER.readValue(value, BatmClearingOutBatmTransAgrDataRootMessage.class);
            } catch (JsonProcessingException e) {
                return false; // не сообщение клиринга
            }
            return typed.test(message);
        });
    }

    private static void requireNotEmpty(Set<String> rrns) {
        if (rrns == null || rrns.isEmpty()) {
            throw new IllegalArgumentException("Нет rrn для поиска сообщения клиринга");
        }
    }

    private static String preview(Set<String> values) {
        List<String> list = new ArrayList<>(values);
        return list.size() <= 3 ? list.toString() : "%s… (всего %d)".formatted(list.subList(0, 3), list.size());
    }
}
