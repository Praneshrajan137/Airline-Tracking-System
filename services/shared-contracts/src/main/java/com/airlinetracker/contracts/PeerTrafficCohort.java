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
 * License-clean ADS-B peer traffic cohort (e.g., adsb.lol ODbL 1.0, or license-attested OpenSky)
 * in the same airport time window.
 * Supports baseline-normalized checks of whether peer commercial flights operated normally.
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
     * UNSCORED_NO_AIRPORT_BASELINE, DISABLED_LICENSE_REQUIRED,
     * OUT_OF_RANGE, UNAVAILABLE, or DEMO_FIXTURE.
     */
    @JsonProperty("cohort_signal")
    private String cohortSignal;

    @JsonProperty("source")
    private String source;

    /** License identifier for attribution/compliance (e.g., "ODbL-1.0", "LICENSE-ATTESTED-OPENSKY"). */
    @JsonProperty("data_license")
    private String dataLicense;

    /** Optional airport-hour baseline percentile threshold used to score cohort_signal. */
    @JsonProperty("baseline_p10_movements")
    private Integer baselineP10Movements;
}
