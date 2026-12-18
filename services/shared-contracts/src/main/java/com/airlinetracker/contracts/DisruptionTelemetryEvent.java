package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/** Canonical Kafka event emitted when a traveler selects a flight instance for verification. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class DisruptionTelemetryEvent implements Serializable {
    private static final long serialVersionUID = 1L;

    @NotNull
    @Valid
    @JsonProperty("flight")
    private FlightData flight;

    @JsonProperty("origin_weather")
    private WeatherObservation originWeather;

    @JsonProperty("destination_weather")
    private WeatherObservation destinationWeather;

    @JsonProperty("nas_programs")
    private List<NasDelayProgram> nasPrograms;

    @JsonProperty("coverage_flags")
    private TelemetryCoverageFlags coverageFlags;

    @JsonProperty("event_created_at")
    private Instant eventCreatedAt;

    @JsonProperty("airline_notice_text")
    private String airlineNoticeText;

    @JsonProperty("weather_window_history")
    private List<WeatherObservation> weatherWindowHistory;

    @JsonProperty("peer_traffic")
    private PeerTrafficCohort peerTraffic;

    @JsonProperty("enroute_hazards")
    private List<EnrouteWeatherHazard> enrouteHazards;

    @JsonProperty("mentioned_hub_airports")
    private List<String> mentionedHubAirports;

    @JsonProperty("hub_weather")
    private List<WeatherObservation> hubWeather;
}
