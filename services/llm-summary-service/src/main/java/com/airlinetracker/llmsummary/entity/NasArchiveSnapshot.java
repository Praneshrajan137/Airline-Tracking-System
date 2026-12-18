package com.airlinetracker.llmsummary.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Historical FAA NAS delay/ground-stop snapshot stored by the continuous collector
 * so post-flight audits can corroborate ephemeral ATC advisories after they expire from live feeds.
 */
@Entity
@Table(name = "nas_archive_snapshots", indexes = {
        @Index(name = "idx_nas_archive_airport_time", columnList = "airport_code,captured_at"),
        @Index(name = "idx_nas_archive_raw_hash", columnList = "raw_xml_sha256")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NasArchiveSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "airport_code", nullable = false, length = 8)
    private String airportCode;

    @Column(name = "program_type", nullable = false, length = 40)
    private String programType;

    @Column(name = "classification", nullable = false, length = 40)
    private String classification;

    @Column(name = "commercial_impact", nullable = false)
    private boolean commercialImpact;

    @Column(name = "reason", length = 512)
    private String reason;

    @Column(name = "avg_delay_minutes")
    private Integer avgDelayMinutes;

    @Column(name = "max_delay_minutes")
    private Integer maxDelayMinutes;

    @Column(name = "effective_window", length = 128)
    private String effectiveWindow;

    @Column(name = "raw_xml_sha256", nullable = false, length = 64)
    private String rawXmlSha256;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;
}
