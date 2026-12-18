package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** Explicit source coverage boundaries so non-US or partial observations are never overstated. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TelemetryCoverageFlags implements Serializable {
    private static final long serialVersionUID = 1L;

    /** US_FAA_COVERED, US_FAA_ARCHIVED_VERIFIED, US_FAA_PAST_UNARCHIVED, NON_US_NO_FAA_FEED, FAA_FEED_UNAVAILABLE, or DEMO_FIXTURE. */
    @JsonProperty("faa_nas_coverage")
    private String faaNasCoverage;

    /** METAR_AVAILABLE, PARTIAL, UNAVAILABLE, or DEMO_FIXTURE. */
    @JsonProperty("weather_coverage")
    private String weatherCoverage;

    @JsonProperty("notes")
    private String notes;

    /** FLIGHT_WINDOW_MATCHED, ARCHIVED_WINDOW_MATCHED, CURRENT_ONLY_CAVEAT, DEMO_FIXTURE, or PARTIAL. */
    @JsonProperty("temporal_alignment")
    private String temporalAlignment;

    @JsonProperty("raw_telemetry_source_hash")
    private String rawTelemetrySourceHash;
}
