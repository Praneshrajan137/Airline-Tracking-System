package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/** Immutable cryptographic receipt for a selected flight instance's captured telemetry and evaluation. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class EvidenceReceipt implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("ident")
    private String ident;

    @JsonProperty("fa_flight_id")
    private String faFlightId;

    @JsonProperty("evidence_hash")
    private String evidenceHash;

    @JsonProperty("hash_algorithm")
    private String hashAlgorithm;

    @JsonProperty("source_checked_at")
    private Instant sourceCheckedAt;

    @JsonProperty("generated_at")
    private Instant generatedAt;

    @JsonProperty("telemetry")
    private DisruptionTelemetryEvent telemetry;

    @JsonProperty("rule_evaluation")
    private RuleEvaluation ruleEvaluation;

    @JsonProperty("brief")
    private GroundedBrief brief;

    @JsonProperty("canonical_payload_json")
    private String canonicalPayloadJson;

    @JsonProperty("snapshot_id")
    private String snapshotId;

    @JsonProperty("sequence_no")
    private Long sequenceNo;

    @JsonProperty("previous_evidence_hash")
    private String previousEvidenceHash;

    @JsonProperty("ed25519_signature")
    private String ed25519Signature;

    @JsonProperty("signer_key_id")
    private String signerKeyId;

    @JsonProperty("public_key_pem")
    private String publicKeyPem;

    /** Envelope version ("flighttruth-v3" binds brief_hash into the Ed25519 signature). */
    @JsonProperty("envelope_version")
    private String envelopeVersion;

    /** SHA-256 hex digest of canonical JSON serialized GroundedBrief (bound in v3 envelope). */
    @JsonProperty("brief_hash")
    private String briefHash;
}
