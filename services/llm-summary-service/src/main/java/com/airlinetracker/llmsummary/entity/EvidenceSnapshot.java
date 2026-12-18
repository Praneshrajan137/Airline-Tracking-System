package com.airlinetracker.llmsummary.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Append-only, hash-chained, Ed25519-signed evidence snapshot capturing telemetry,
 * deterministic rule evaluation, and verified grounded brief.
 */
@Entity
@Table(name = "evidence_snapshots",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_evidence_fa_flight_seq", columnNames = {"fa_flight_id", "sequence_no"})
        },
        indexes = {
                @Index(name = "idx_evidence_ident", columnList = "ident"),
                @Index(name = "idx_evidence_fa_flight_seq", columnList = "fa_flight_id,sequence_no")
        })
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvidenceSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "snapshot_id", nullable = false, unique = true, length = 36)
    private String snapshotId;

    @Column(name = "ident", nullable = false, length = 50)
    private String ident;

    @Column(name = "fa_flight_id", nullable = false, length = 100)
    private String faFlightId;

    @Column(name = "sequence_no", nullable = false)
    private Long sequenceNo;

    @Column(name = "previous_evidence_hash", nullable = false, length = 64)
    private String previousEvidenceHash;

    @Column(name = "evidence_hash", nullable = false, length = 64)
    private String evidenceHash;

    @Column(name = "hash_algorithm", nullable = false, length = 20)
    private String hashAlgorithm;

    @Column(name = "ed25519_signature", nullable = false, length = 256)
    private String ed25519Signature;

    @Column(name = "signer_key_id", nullable = false, length = 64)
    private String signerKeyId;

    @Column(name = "public_key_pem", nullable = false, columnDefinition = "TEXT")
    private String publicKeyPem;

    @Column(name = "verification_status", nullable = false, length = 40)
    private String verificationStatus;

    @Column(name = "canonical_payload_json", nullable = false, columnDefinition = "TEXT")
    private String canonicalPayloadJson;

    @Column(name = "telemetry_json", nullable = false, columnDefinition = "TEXT")
    private String telemetryJson;

    @Column(name = "rule_evaluation_json", nullable = false, columnDefinition = "TEXT")
    private String ruleEvaluationJson;

    @Column(name = "brief_json", nullable = false, columnDefinition = "TEXT")
    private String briefJson;

    @Column(name = "envelope_version", length = 24)
    private String envelopeVersion;

    @Column(name = "brief_hash", length = 64)
    private String briefHash;

    @Column(name = "source_checked_at")
    private Instant sourceCheckedAt;

    @Column(name = "generated_at", nullable = false, updatable = false)
    private Instant generatedAt;

    @PrePersist
    protected void onCreate() {
        if (generatedAt == null) generatedAt = Instant.now();
        if (hashAlgorithm == null) hashAlgorithm = "SHA-256";
    }
}
