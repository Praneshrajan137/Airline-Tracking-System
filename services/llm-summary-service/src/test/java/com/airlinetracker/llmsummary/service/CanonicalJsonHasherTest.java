package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.RuleEvaluation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CanonicalJsonHasherTest {
    private final CanonicalJsonHasher hasher = new CanonicalJsonHasher();

    @Test
    void producesIdenticalSha256AcrossRepeatedRunsAndDetectsTampering() {
        Instant checkedAt = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event1 = sampleEvent("Delayed", checkedAt);
        DisruptionTelemetryEvent event2 = sampleEvent("Delayed", checkedAt);
        DisruptionTelemetryEvent tampered = sampleEvent("Weather Delay", checkedAt);

        RuleEvaluation eval = RuleEvaluation.builder()
                .corroborationStatus("LOCAL_WX_CLEAR_NO_NAS")
                .eu261Signal("NOT_TRIGGERED")
                .usDotSignal("REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY")
                .ruleVersion("flighttruth-rules-1.0")
                .build();

        var first = hasher.hashEvidence(event1, eval, checkedAt);
        var second = hasher.hashEvidence(event2, eval, checkedAt);
        var modified = hasher.hashEvidence(tampered, eval, checkedAt);

        assertThat(first.sha256Hex()).hasSize(64).isEqualTo(second.sha256Hex());
        assertThat(first.sha256Hex()).isNotEqualTo(modified.sha256Hex());
        assertThat(CanonicalJsonHasher.sha256Hex(first.canonicalPayloadJson())).isEqualTo(first.sha256Hex());
    }

    private static DisruptionTelemetryEvent sampleEvent(String status, Instant checkedAt) {
        return DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-1")
                        .ident("DAL777")
                        .status(status)
                        .origin("KATL")
                        .destination("KJFK")
                        .checkedAt(checkedAt)
                        .build())
                .nasPrograms(List.of())
                .eventCreatedAt(checkedAt)
                .build();
    }
}
