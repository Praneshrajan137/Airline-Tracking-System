package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/** Terminal airport weather observation (METAR) from NOAA AviationWeather or demo fixture. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class WeatherObservation implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("airport_code")
    private String airportCode;

    /** VFR, MVFR, IFR, LIFR, or UNKNOWN. */
    @JsonProperty("flight_category")
    private String flightCategory;

    @JsonProperty("visibility_statute_mi")
    private Double visibilityStatuteMi;

    @JsonProperty("wind_dir_degrees")
    private Integer windDirDegrees;

    @JsonProperty("wind_speed_kt")
    private Integer windSpeedKt;

    @JsonProperty("wind_gust_kt")
    private Integer windGustKt;

    @JsonProperty("ceiling_ft")
    private Integer ceilingFt;

    @JsonProperty("wx_string")
    private String wxString;

    @JsonProperty("raw_metar")
    private String rawMetar;

    @JsonProperty("observed_at")
    private Instant observedAt;

    @JsonProperty("source")
    private String source;

    /** METAR_AVAILABLE, UNAVAILABLE, or DEMO_FIXTURE. */
    @JsonProperty("coverage_status")
    private String coverageStatus;

    @JsonProperty("window_aligned")
    private Boolean windowAligned;

    @JsonProperty("selection_reason")
    private String selectionReason;

    @JsonProperty("window_observation_count")
    private Integer windowObservationCount;
}
