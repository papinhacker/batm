package ru.vtb.core.models.kafka.batm_zod_out_batm_trans_agr_zod;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * batm_zod-out-batm_trans_agr-zod: переключение операционного дня
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatmZodOutBatmTransAgrZodRootMessage {

    @JsonProperty("messageId")
    private String messageId;

    @JsonProperty("operdayDate")
    private String operdayDate;
}
