package com.airlinetracker.llmsummary.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Immutable SHA-256 evidence snapshot capturing telemetry, rule evaluation, and verified brief. */
@Entity
@Table(name = "evidence_snapshots", indexes = {
        @Index(name = "idx_evidence_ident", columnList = "ident")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvidenceSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ident", nullable = false, length = 50)
    private String ident;

    @Column(name = "fa_flight_id", nullable = false, unique = true, length = 100)
    private String faFlightId;

    @Column(name = "evidence_hash", nullable = false, length = 64)
    private String evidenceHash;

    @Column(name = "hash_algorithm", nullable = false, length = 20)
    private String hashAlgorithm;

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

    @Column(name = "source_checked_at")
    private Instant sourceCheckedAt;

    @Column(name = "generated_at", nullable = false, updatable = false)
    private Instant generatedAt;

    @Column(name = "last_updated_at", nullable = false)
    private Instant lastUpdatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (generatedAt == null) generatedAt = now;
        if (lastUpdatedAt == null) lastUpdatedAt = now;
        if (hashAlgorithm == null) hashAlgorithm = "SHA-256";
    }

    @PreUpdate
    protected void onUpdate() {
        lastUpdatedAt = Instant.now();
    }
}
