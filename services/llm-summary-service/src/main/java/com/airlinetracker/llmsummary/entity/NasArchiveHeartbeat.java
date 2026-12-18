package com.airlinetracker.llmsummary.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Records every scheduled FAA NAS poll (including 0-program "all clear" snapshots)
 * so historical audits can distinguish verified-clear past airspace from unarchived gaps.
 */
@Entity
@Table(name = "nas_archive_heartbeats", indexes = {
        @Index(name = "idx_nas_heartbeat_captured_at", columnList = "captured_at")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NasArchiveHeartbeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "raw_xml_sha256", nullable = false, length = 64)
    private String rawXmlSha256;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "program_count", nullable = false)
    private int programCount;

    @Column(name = "commercial_program_count", nullable = false)
    private int commercialProgramCount;
}
