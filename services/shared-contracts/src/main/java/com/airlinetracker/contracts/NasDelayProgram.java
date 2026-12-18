package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/** Active FAA National Airspace System constraint (Ground Stop, GDP, Closure, or Delay). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NasDelayProgram implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("airport_code")
    private String airportCode;

    @JsonProperty("program_type")
    private String programType;

    @JsonProperty("reason")
    private String reason;

    @JsonProperty("avg_delay_minutes")
    private Integer avgDelayMinutes;

    @JsonProperty("max_delay_minutes")
    private Integer maxDelayMinutes;

    @JsonProperty("effective_window")
    private String effectiveWindow;

    @JsonProperty("source")
    private String source;

    @JsonProperty("checked_at")
    private Instant checkedAt;

    /** True for scheduled commercial disruptions; false for standing GA/military/VTOL/diversion NOTAMs. */
    @JsonProperty("commercial_impact")
    private Boolean commercialImpact;

    /** COMMERCIAL_GROUND_STOP, COMMERCIAL_GROUND_DELAY, COMMERCIAL_CLOSURE, COMMERCIAL_ARR_DEP_DELAY, or NON_COMMERCIAL_NOTAM. */
    @JsonProperty("classification")
    private String classification;
}
