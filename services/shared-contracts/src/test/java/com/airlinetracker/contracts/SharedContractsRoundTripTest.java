package com.airlinetracker.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SharedContractsRoundTripTest {
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void preservesAllTelemetryAndTimezoneFieldsAcrossSerialization() throws Exception {
        FlightData flight = FlightData.builder()
                .faFlightId("UAL123-DEMO-20261218-1")
                .ident("UAL123")
                .status("En-Route / In Flight")
                .origin("KORD")
                .originName("Chicago O'Hare")
                .originCity("Chicago")
                .originTimezone("America/Chicago")
                .destination("KLAX")
                .destinationName("Los Angeles International")
                .destinationCity("Los Angeles")
                .destinationTimezone("America/Los_Angeles")
                .lastPositionAt(Instant.parse("2026-12-18T10:00:00Z"))
                .checkedAt(Instant.parse("2026-12-18T10:04:00Z"))
                .dataSource("Demo fixture")
                .cacheStatus("DEMO_FIXTURE")
                .build();

        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(flight)
                .originWeather(WeatherObservation.builder()
                        .airportCode("KORD")
                        .flightCategory("VFR")
                        .visibilityStatuteMi(10.0)
                        .source("NOAA AviationWeather")
                        .coverageStatus("METAR_AVAILABLE")
                        .build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage("US_FAA_COVERED")
                        .weatherCoverage("METAR_AVAILABLE")
                        .build())
                .eventCreatedAt(Instant.parse("2026-12-18T10:04:00Z"))
                .build();

        String json = mapper.writeValueAsString(event);
        DisruptionTelemetryEvent restored = mapper.readValue(json, DisruptionTelemetryEvent.class);

        assertThat(restored.getFlight().getOriginTimezone()).isEqualTo("America/Chicago");
        assertThat(restored.getFlight().getDestinationTimezone()).isEqualTo("America/Los_Angeles");
        assertThat(restored.getFlight().getOriginName()).isEqualTo("Chicago O'Hare");
        assertThat(restored.getFlight().getLastPositionAt()).isEqualTo(Instant.parse("2026-12-18T10:00:00Z"));
        assertThat(restored.getOriginWeather().getFlightCategory()).isEqualTo("VFR");
        assertThat(restored.getCoverageFlags().getFaaNasCoverage()).isEqualTo("US_FAA_COVERED");
    }
}
