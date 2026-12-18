package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.RuleEvaluation;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/** Deterministic canonical serializer and SHA-256 digester for immutable disruption evidence. */
@Component
public class CanonicalJsonHasher {
    private static final ObjectMapper CANONICAL_MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .build();

    public record CanonicalEvidence(String canonicalPayloadJson, String sha256Hex) {}

    private record EvidencePayload(
            @JsonProperty("rule_evaluation") RuleEvaluation ruleEvaluation,
            @JsonProperty("source_checked_at") Instant sourceCheckedAt,
            @JsonProperty("telemetry") DisruptionTelemetryEvent telemetry) {}

    public CanonicalEvidence hashEvidence(
            DisruptionTelemetryEvent telemetry,
            RuleEvaluation ruleEvaluation,
            Instant sourceCheckedAt) {
        try {
            String canonicalJson = CANONICAL_MAPPER.writeValueAsString(
                    new EvidencePayload(ruleEvaluation, sourceCheckedAt, telemetry));
            return new CanonicalEvidence(canonicalJson, sha256Hex(canonicalJson));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize canonical disruption evidence", exception);
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
        }
    }

    public String toJson(Object value) {
        try {
            return CANONICAL_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize evidence component", exception);
        }
    }

    public <T> T fromJson(String json, Class<T> type) {
        try {
            return CANONICAL_MAPPER.readValue(json, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to deserialize evidence component", exception);
        }
    }
}
