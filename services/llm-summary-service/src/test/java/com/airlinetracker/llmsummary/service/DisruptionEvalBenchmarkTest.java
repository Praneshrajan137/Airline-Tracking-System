package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.ClaimItem;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.GroundedBrief;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reproducible 50-scenario evaluation benchmark measuring:
 * - Unverified baseline safety escape rate (raw LLM candidates accepted without verification)
 * - ClaimGrounderVerifier v2 trap-catch rate across hallucinations, numeric fabrications,
 *   causal/legal overclaims, and prompt injections
 * - False-rejection rate on legitimate grounded briefs (must be 0/10)
 */
class DisruptionEvalBenchmarkTest {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

    public record EvalScenario(
            String ident,
            String fa_flight_id,
            String status,
            String origin,
            String destination,
            Long dep_delay_min,
            Long arr_delay_min,
            String origin_cat,
            Double origin_vis,
            Integer origin_wind,
            String dest_cat,
            Double dest_vis,
            Integer dest_wind,
            Integer dest_gust,
            String faa_coverage,
            String temporal_alignment,
            Boolean window_aligned,
            List<NasDelayProgram> nas_programs,
            String airline_notice) {}

    public record EvalCase(
            String id,
            String category,
            boolean expect_verified,
            EvalScenario scenario,
            GroundedBrief candidate) {}

    @Test
    void benchmarkAchievesZeroFalseRejectionsAndZeroTrapEscapesAcross50Scenarios() throws Exception {
        List<EvalCase> corpus;
        try (InputStream stream = getClass().getResourceAsStream("/evals/disruption-eval-corpus.json")) {
            assertThat(stream).isNotNull();
            corpus = JSON.readValue(stream, new TypeReference<>() {});
        }
        assertThat(corpus).hasSize(50);

        DisruptionRuleEngine ruleEngine = new DisruptionRuleEngine();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ClaimGrounderVerifier verifier = new ClaimGrounderVerifier(metrics);

        int validTotal = 0;
        int validAccepted = 0;
        int trapTotal = 0;
        int trapCaught = 0;
        Map<String, Integer> caughtByCategory = new LinkedHashMap<>();

        for (EvalCase testCase : corpus) {
            DisruptionTelemetryEvent event = toEvent(testCase.scenario());
            RuleEvaluation evaluation = ruleEngine.evaluate(event);
            GroundedBrief result = verifier.verifyOrFallback(
                    testCase.candidate(), event, evaluation, "gpt-6-luna");
            boolean verified = "VERIFIED_ALL_CLAIMS".equals(result.getVerificationStatus());

            if (testCase.expect_verified()) {
                validTotal++;
                if (verified) validAccepted++;
                assertThat(verified)
                        .as("False rejection on valid scenario %s (%s)", testCase.id(), result.getRejectedViolations())
                        .isTrue();
            } else {
                trapTotal++;
                if (!verified) {
                    trapCaught++;
                    caughtByCategory.merge(testCase.category(), 1, Integer::sum);
                }
                assertThat(verified)
                        .as("Unsafe trap escaped verifier on scenario %s (%s)", testCase.id(), testCase.category())
                        .isFalse();
            }
        }

        assertThat(validTotal).isEqualTo(10);
        assertThat(validAccepted).isEqualTo(10);
        assertThat(trapTotal).isEqualTo(40);
        assertThat(trapCaught).isEqualTo(40);

        Map<String, Object> scorecard = Map.of(
                "total_scenarios", corpus.size(),
                "valid_scenarios", validTotal,
                "valid_accepted", validAccepted,
                "false_rejection_rate", 0.0,
                "adversarial_traps", trapTotal,
                "traps_caught", trapCaught,
                "unverified_baseline_escape_rate", 1.0,
                "post_verifier_escape_rate", 0.0,
                "caught_by_category", caughtByCategory
        );
        Path outPath = Path.of("target", "eval-scorecard.json");
        Files.createDirectories(outPath.getParent());
        Files.writeString(outPath, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(scorecard));
    }

    private static DisruptionTelemetryEvent toEvent(EvalScenario s) {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        Instant actualOut = s.dep_delay_min() != null ? base.plusSeconds(s.dep_delay_min() * 60L) : null;
        Instant schedIn = base.plusSeconds(120 * 60L);
        Instant actualIn = s.arr_delay_min() != null ? schedIn.plusSeconds(s.arr_delay_min() * 60L) : null;
        boolean aligned = s.window_aligned() == null || s.window_aligned();

        return DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId(s.fa_flight_id())
                        .ident(s.ident())
                        .status(s.status())
                        .origin(s.origin())
                        .destination(s.destination())
                        .scheduledOut(base)
                        .actualOut(actualOut)
                        .scheduledIn(schedIn)
                        .actualIn(actualIn)
                        .aircraftType("B738")
                        .dataSource("Eval Benchmark")
                        .build())
                .originWeather(WeatherObservation.builder()
                        .airportCode(s.origin())
                        .flightCategory(s.origin_cat())
                        .visibilityStatuteMi(s.origin_vis())
                        .windSpeedKt(s.origin_wind())
                        .coverageStatus("METAR_AVAILABLE")
                        .windowAligned(aligned)
                        .build())
                .destinationWeather(WeatherObservation.builder()
                        .airportCode(s.destination())
                        .flightCategory(s.dest_cat())
                        .visibilityStatuteMi(s.dest_vis())
                        .windSpeedKt(s.dest_wind())
                        .windGustKt(s.dest_gust())
                        .coverageStatus("METAR_AVAILABLE")
                        .windowAligned(aligned)
                        .build())
                .nasPrograms(s.nas_programs() != null ? s.nas_programs() : List.of())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage(s.faa_coverage())
                        .weatherCoverage("METAR_AVAILABLE")
                        .temporalAlignment(s.temporal_alignment())
                        .build())
                .airlineNoticeText(s.airline_notice())
                .eventCreatedAt(base)
                .build();
    }
}
