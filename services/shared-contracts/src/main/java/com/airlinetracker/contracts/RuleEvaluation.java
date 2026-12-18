package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** Deterministic rule output evaluating delay magnitude, corroboration, and informational rights signals. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RuleEvaluation implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("departure_delay_minutes")
    private Long departureDelayMinutes;

    @JsonProperty("arrival_delay_minutes")
    private Long arrivalDelayMinutes;

    /**
     * NAS_OR_SEVERE_WX_PRESENT, LOCAL_WX_CLEAR_NO_NAS, INCONCLUSIVE_COVERAGE, or NOT_DELAYED.
     */
    @JsonProperty("corroboration_status")
    private String corroborationStatus;

    /**
     * ELIGIBLE_SIGNAL_250, ELIGIBLE_SIGNAL_400, ELIGIBLE_SIGNAL_600,
     * INCONCLUSIVE_COVERAGE, or NOT_TRIGGERED.
     */
    @JsonProperty("eu261_signal")
    private String eu261Signal;

    /**
     * REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY, CARE_CHECK_CONTROLLABLE,
     * INCONCLUSIVE_COVERAGE, or NOT_TRIGGERED.
     */
    @JsonProperty("us_dot_signal")
    private String usDotSignal;

    @JsonProperty("coverage_caveat")
    private String coverageCaveat;

    @JsonProperty("jurisdiction_note")
    private String jurisdictionNote;

    @JsonProperty("rule_version")
    private String ruleVersion;

    @JsonProperty("rebooking_forfeiture_warning")
    private String rebookingForfeitureWarning;

    @JsonProperty("excuse_consistency_signal")
    private String excuseConsistencySignal;

    @JsonProperty("parsed_excuse_category")
    private String parsedExcuseCategory;

    @JsonProperty("peer_traffic_signal")
    private String peerTrafficSignal;

    @JsonProperty("known_hazard_signal")
    private String knownHazardSignal;
}
