package ru.vtb.core.models.kafka.batm_zod_in_batm_trans_agr_zod_result;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * batm_zod-in-batm_trans_agr-zod_result: результат переключения операционного дня
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatmZodInBatmTransAgrZodResultRootMessage {

    @JsonProperty("statusLoad")
    private String statusLoad;

    @JsonProperty("originalMessageId")
    private String originalMessageId;
}
