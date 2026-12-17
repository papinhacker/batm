package ru.vtb.core.models.kafka.batm_zod_in_batm_clearing_clearing_day;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * batm_zod-in-batm_clearing-clearing_day: batm_clearing получил рейс клиринга
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatmZodInBatmClearingClearingDayRootMessage {

    @JsonProperty("messageId")
    private String messageId;

    @JsonProperty("systemSource")
    private String systemSource;

    @JsonProperty("clearingFile")
    private String clearingFile;
}
