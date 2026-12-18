package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.EnrouteWeatherHazard;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.PeerTrafficCohort;
import com.airlinetracker.contracts.WeatherObservation;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Deterministic, clearly labeled open-telemetry fixtures for offline demos. */
final class DemoTelemetryFixtures {
    private DemoTelemetryFixtures() {}

    static PeerTrafficCohort peerTrafficFor(String ident, String originIcao, String destIcao) {
        String upperIdent = ident == null ? "" : ident.toUpperCase(Locale.ROOT);
        Instant end = Instant.now().minusSeconds(600);
        Instant begin = end.minusSeconds(5400);
        if ("DL400".equals(upperIdent)) {
            return PeerTrafficCohort.builder()
                    .originAirport(originIcao)
                    .destinationAirport(destIcao)
                    .originDeparturesObserved(11)
                    .destinationArrivalsObserved(3)
                    .sampleCallsigns(List.of("DAL102", "JBU415", "AAL88"))
                    .windowBegin(begin)
                    .windowEnd(end)
                    .cohortSignal("REDUCED_TRAFFIC_OBSERVED")
                    .source("Demo fixture (synthetic ADS-B cohort — not live data)")
                    .dataLicense("DEMO-FIXTURE")
                    .build();
        }
        return PeerTrafficCohort.builder()
                .originAirport(originIcao)
                .destinationAirport(destIcao)
                .originDeparturesObserved(14)
                .destinationArrivalsObserved(12)
                .sampleCallsigns(List.of("UAL402", "AAL188", "JBU512", "SWA219"))
                .windowBegin(begin)
                .windowEnd(end)
                .cohortSignal("DEMO_FIXTURE")
                .source("Demo fixture (synthetic ADS-B cohort — not live data)")
                .dataLicense("DEMO-FIXTURE")
                .build();
    }

    static List<EnrouteWeatherHazard> hazardsFor(String ident, String originIcao, String destIcao) {
        String upperIdent = ident == null ? "" : ident.toUpperCase(Locale.ROOT);
        if ("DL400".equals(upperIdent)) {
            return List.of(EnrouteWeatherHazard.builder()
                    .hazardType("TAF_IFR_FORECAST")
                    .areaOrAirport(destIcao != null ? destIcao : "KJFK")
                    .phenomenon("Low ceilings / MVFR rain forecast")
                    .issuedAt(Instant.now().minusSeconds(8 * 3600L))
                    .validFrom(Instant.now().minusSeconds(6 * 3600L))
                    .validTo(Instant.now().plusSeconds(6 * 3600L))
                    .summary("Demo TAF forecast for KJFK showing MVFR ceilings prior to scheduled departure.")
                    .build());
        }
        return List.of();
    }

    static WeatherObservation weatherFor(String ident, String airportCode) {
        Instant observedAt = Instant.now().minusSeconds(600);
        String upperIdent = ident == null ? "" : ident.toUpperCase(Locale.ROOT);
        if ("DL400".equals(upperIdent) && "KJFK".equals(airportCode)) {
            return WeatherObservation.builder()
                    .airportCode("KJFK")
                    .flightCategory("MVFR")
                    .visibilityStatuteMi(4.0)
                    .windDirDegrees(40)
                    .windSpeedKt(16)
                    .windGustKt(24)
                    .ceilingFt(1_800)
                    .wxString("-RA BR")
                    .rawMetar("DEMO METAR KJFK 04016G24KT 4SM -RA BR BKN018")
                    .observedAt(observedAt)
                    .source("Demo fixture (NOAA METAR format)")
                    .coverageStatus("DEMO_FIXTURE")
                    .windowAligned(true)
                    .selectionReason("DEMO_FIXTURE")
                    .windowObservationCount(1)
                    .build();
        }
        return WeatherObservation.builder()
                .airportCode(airportCode)
                .flightCategory("VFR")
                .visibilityStatuteMi(10.0)
                .windDirDegrees(260)
                .windSpeedKt(9)
                .rawMetar("DEMO METAR " + airportCode + " 26009KT 10SM FEW250")
                .observedAt(observedAt)
                .source("Demo fixture (NOAA METAR format)")
                .coverageStatus("DEMO_FIXTURE")
                .windowAligned(true)
                .selectionReason("DEMO_FIXTURE")
                .windowObservationCount(1)
                .build();
    }

    static FaaNasStatusClient.NasQueryResult nasFor(String ident, String originIcao, String destIcao, boolean bothUs) {
        String upperIdent = ident == null ? "" : ident.toUpperCase(Locale.ROOT);
        if (!bothUs) {
            return new FaaNasStatusClient.NasQueryResult(List.of(), "NON_US_NO_FAA_FEED");
        }
        if ("DL400".equals(upperIdent) && "KJFK".equalsIgnoreCase(destIcao)) {
            return new FaaNasStatusClient.NasQueryResult(
                    List.of(NasDelayProgram.builder()
                            .airportCode("JFK")
                            .programType("GROUND_DELAY")
                            .reason("low ceilings")
                            .avgDelayMinutes(39)
                            .maxDelayMinutes(95)
                            .source("Demo fixture (FAA NAS format)")
                            .checkedAt(Instant.now())
                            .commercialImpact(true)
                            .classification("COMMERCIAL_GROUND_DELAY")
                            .build()),
                    "DEMO_FIXTURE");
        }
        return new FaaNasStatusClient.NasQueryResult(List.of(), "DEMO_FIXTURE");
    }
}
