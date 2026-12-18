package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DisruptionRuleEngineTest {
    private final DisruptionRuleEngine engine = new DisruptionRuleEngine();

    @Test
    void detectsClearLocalWeatherWithUsFaaCoverageAndCaveat() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-1")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(210 * 60L))
                        .scheduledIn(base.plusSeconds(120 * 60L))
                        .actualIn(base.plusSeconds(330 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KATL").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("US_FAA_COVERED").weatherCoverage("METAR_AVAILABLE").build())
                .build();

        RuleEvaluation eval = engine.evaluate(event);

        assertThat(eval.getDepartureDelayMinutes()).isEqualTo(210L);
        assertThat(eval.getArrivalDelayMinutes()).isEqualTo(210L);
        assertThat(eval.getCorroborationStatus()).isEqualTo("LOCAL_WX_CLEAR_NO_NAS");
        assertThat(eval.getEu261Signal()).isEqualTo("NOT_TRIGGERED");
        assertThat(eval.getUsDotSignal()).isEqualTo("REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY");
        assertThat(eval.getCoverageCaveat()).contains("en-route");
    }

    @Test
    void detectsActiveNasOrIfrWeatherAsCorroboratedConstraint() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("UAL100-1")
                        .ident("UAL100")
                        .status("Delayed")
                        .origin("KORD")
                        .destination("KSFO")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(65 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KORD").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .destinationWeather(WeatherObservation.builder().airportCode("KSFO").flightCategory("IFR").coverageStatus("METAR_AVAILABLE").build())
                .nasPrograms(List.of(NasDelayProgram.builder().airportCode("SFO").programType("GROUND_DELAY").reason("low ceilings").avgDelayMinutes(39).build()))
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("US_FAA_COVERED").weatherCoverage("METAR_AVAILABLE").build())
                .build();

        RuleEvaluation eval = engine.evaluate(event);

        assertThat(eval.getCorroborationStatus()).isEqualTo("NAS_OR_SEVERE_WX_PRESENT");
        assertThat(eval.getUsDotSignal()).isEqualTo("NOT_TRIGGERED");
    }

    @Test
    void enforcesEu261Boundary179Vs180MinutesAndNonUsCoverageGuard() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent justBelow = euOutboundFlight("BA179", "EGLL", "KJFK", base, 179);
        DisruptionTelemetryEvent atThreshold = euOutboundFlight("BA180", "EGLL", "KJFK", base, 180);

        RuleEvaluation belowEval = engine.evaluate(justBelow);
        RuleEvaluation atEval = engine.evaluate(atThreshold);

        assertThat(belowEval.getEu261Signal()).isEqualTo("NOT_TRIGGERED");
        assertThat(belowEval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
        assertThat(atEval.getEu261Signal()).isEqualTo("ELIGIBLE_SIGNAL_600");
        assertThat(atEval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
    }

    private static DisruptionTelemetryEvent euOutboundFlight(
            String ident, String origin, String dest, Instant base, int arrDelayMin) {
        return DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId(ident + "-1")
                        .ident(ident)
                        .status("Landed")
                        .origin(origin)
                        .destination(dest)
                        .scheduledIn(base)
                        .actualIn(base.plusSeconds(arrDelayMin * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode(origin).flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .destinationWeather(WeatherObservation.builder().airportCode(dest).flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("NON_US_NO_FAA_FEED").weatherCoverage("METAR_AVAILABLE").build())
                .build();
    }
}
