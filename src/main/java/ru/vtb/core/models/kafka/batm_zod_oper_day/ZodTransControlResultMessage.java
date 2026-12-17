package ru.vtb.core.models.kafka.batm_zod_oper_day;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Ответ сервиса в batm_zod-in-*-trans_control
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ZodTransControlResultMessage {

    @JsonProperty("originalMessageId")
    private String originalMessageId;

    @JsonProperty("operDate")
    private String operDate;

    @JsonProperty("systemSource")
    private String systemSource;

    @JsonProperty("status")
    private String status;
}
