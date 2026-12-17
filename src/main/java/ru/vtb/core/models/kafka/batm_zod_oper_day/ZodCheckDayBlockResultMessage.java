package ru.vtb.core.models.kafka.batm_zod_oper_day;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Ответ batm_transactions_agr в batm_zod-in-batm_transactions_agr-check_day_block
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ZodCheckDayBlockResultMessage {

    @JsonProperty("originalMessageId")
    private String originalMessageId;

    @JsonProperty("operDate")
    private String operDate;

    @JsonProperty("status")
    private String status;
}
