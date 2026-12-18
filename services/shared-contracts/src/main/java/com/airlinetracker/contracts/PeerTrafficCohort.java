package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/**
 * OpenSky ADS-B peer traffic cohort in the same airport time window.
 * Directly supports the courtroom/ClaimTech test: "did other commercial flights operate normally?"
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PeerTrafficCohort implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("origin_airport")
    private String originAirport;

    @JsonProperty("destination_airport")
    private String destinationAirport;

    @JsonProperty("origin_departures_observed")
    private Integer originDeparturesObserved;

    @JsonProperty("destination_arrivals_observed")
    private Integer destinationArrivalsObserved;

    @JsonProperty("sample_callsigns")
    private List<String> sampleCallsigns;

    @JsonProperty("window_begin")
    private Instant windowBegin;

    @JsonProperty("window_end")
    private Instant windowEnd;

    /**
     * NORMAL_TRAFFIC_OPERATING, REDUCED_TRAFFIC_OBSERVED, NO_MOVEMENTS_OBSERVED,
     * OUT_OF_RANGE, UNAVAILABLE, or DEMO_FIXTURE.
     */
    @JsonProperty("cohort_signal")
    private String cohortSignal;

    @JsonProperty("source")
    private String source;
}
