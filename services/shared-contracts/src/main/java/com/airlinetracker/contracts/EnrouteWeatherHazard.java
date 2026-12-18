package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * Forecast (TAF) or en-route convective/turbulence advisory (SIGMET) captured from NOAA AviationWeather.
 * Supports en-route disruption corroboration and credit-card "Known Hazard" forecast timing checks.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class EnrouteWeatherHazard implements Serializable {
    private static final long serialVersionUID = 1L;

    /** SIGMET, TAF_CONVECTIVE, or TAF_IFR_FORECAST. */
    @JsonProperty("hazard_type")
    private String hazardType;

    @JsonProperty("area_or_airport")
    private String areaOrAirport;

    @JsonProperty("phenomenon")
    private String phenomenon;

    @JsonProperty("issued_at")
    private Instant issuedAt;

    @JsonProperty("valid_from")
    private Instant validFrom;

    @JsonProperty("valid_to")
    private Instant validTo;

    @JsonProperty("summary")
    private String summary;
}
