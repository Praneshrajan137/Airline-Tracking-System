package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** Optional request body when queuing a flight instance verification with an airline notice/excuse. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SummaryRetryRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    @Size(max = 2000)
    @JsonProperty("airline_notice")
    private String airlineNotice;
}
