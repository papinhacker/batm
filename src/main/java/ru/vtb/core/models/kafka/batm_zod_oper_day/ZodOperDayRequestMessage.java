package ru.vtb.core.models.kafka.batm_zod_oper_day;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Запрос batm_zod сервису в batm_zod-out-*-trans_control, -check_day_block, -oper_day_block
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ZodOperDayRequestMessage {

    @JsonProperty("messageId")
    private String messageId;

    @JsonProperty("operDate")
    private String operDate;
}
