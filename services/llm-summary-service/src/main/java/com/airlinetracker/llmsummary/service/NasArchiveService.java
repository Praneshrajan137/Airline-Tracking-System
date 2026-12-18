package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.llmsummary.entity.NasArchiveHeartbeat;
import com.airlinetracker.llmsummary.entity.NasArchiveSnapshot;
import com.airlinetracker.llmsummary.repository.NasArchiveHeartbeatRepository;
import com.airlinetracker.llmsummary.repository.NasArchiveSnapshotRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Persists and queries historical FAA NAS delay/ground-stop snapshots and poll heartbeats
 * so post-flight audits can distinguish verified-clear windows from unarchived gaps.
 */
@Service
public class NasArchiveService {
    private final NasArchiveSnapshotRepository repository;
    private final NasArchiveHeartbeatRepository heartbeatRepository;

    @Autowired
    public NasArchiveService(
            NasArchiveSnapshotRepository repository,
            NasArchiveHeartbeatRepository heartbeatRepository) {
        this.repository = repository;
        this.heartbeatRepository = heartbeatRepository;
    }

    public NasArchiveService(NasArchiveSnapshotRepository repository) {
        this(repository, null);
    }

    @Transactional
    public int archiveSnapshot(String rawXmlSha256, Instant capturedAt, List<NasDelayProgram> programs) {
        if (rawXmlSha256 == null || rawXmlSha256.isBlank()) {
            return 0;
        }
        Instant timestamp = capturedAt != null ? capturedAt : Instant.now();
        List<NasDelayProgram> safePrograms = programs == null ? List.of() : programs;

        if (heartbeatRepository != null) {
            int commercialCount = (int) safePrograms.stream()
                    .filter(p -> p.getCommercialImpact() == null || Boolean.TRUE.equals(p.getCommercialImpact()))
                    .count();
            heartbeatRepository.save(NasArchiveHeartbeat.builder()
                    .rawXmlSha256(rawXmlSha256)
                    .capturedAt(timestamp)
                    .programCount(safePrograms.size())
                    .commercialProgramCount(commercialCount)
                    .build());
        }

        if (safePrograms.isEmpty() || repository.existsByRawXmlSha256(rawXmlSha256)) {
            return 0;
        }
        List<NasArchiveSnapshot> entities = safePrograms.stream()
                .filter(p -> p.getAirportCode() != null && !p.getAirportCode().isBlank())
                .map(p -> NasArchiveSnapshot.builder()
                        .airportCode(p.getAirportCode().trim().toUpperCase(Locale.ROOT))
                        .programType(nonNullOr(p.getProgramType(), "UNKNOWN"))
                        .classification(nonNullOr(p.getClassification(), "COMMERCIAL_ARR_DEP_DELAY"))
                        .commercialImpact(p.getCommercialImpact() == null || Boolean.TRUE.equals(p.getCommercialImpact()))
                        .reason(truncate(p.getReason(), 512))
                        .avgDelayMinutes(p.getAvgDelayMinutes())
                        .maxDelayMinutes(p.getMaxDelayMinutes())
                        .effectiveWindow(truncate(p.getEffectiveWindow(), 128))
                        .rawXmlSha256(rawXmlSha256)
                        .capturedAt(timestamp)
                        .build())
                .toList();
        repository.saveAll(entities);
        return entities.size();
    }

    public long countHeartbeats(Instant start, Instant end) {
        if (heartbeatRepository == null || start == null || end == null) {
            return 0L;
        }
        return heartbeatRepository.countByCapturedAtBetween(start, end);
    }

    public List<NasDelayProgram> queryWindow(List<String> airportLids, Instant start, Instant end) {
        if (airportLids == null || airportLids.isEmpty() || start == null || end == null) {
            return List.of();
        }
        List<String> normalized = airportLids.stream()
                .filter(c -> c != null && !c.isBlank())
                .map(c -> c.trim().toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
        if (normalized.isEmpty()) return List.of();

        List<NasArchiveSnapshot> rows = repository
                .findByAirportCodeInAndCapturedAtBetweenOrderByCapturedAtDesc(normalized, start, end);
        Map<String, NasDelayProgram> deduped = new LinkedHashMap<>();
        for (NasArchiveSnapshot row : rows) {
            String key = row.getAirportCode() + "|" + row.getProgramType() + "|" + row.getReason();
            deduped.putIfAbsent(key, NasDelayProgram.builder()
                    .airportCode(row.getAirportCode())
                    .programType(row.getProgramType())
                    .reason(row.getReason())
                    .avgDelayMinutes(row.getAvgDelayMinutes())
                    .maxDelayMinutes(row.getMaxDelayMinutes())
                    .effectiveWindow(row.getEffectiveWindow())
                    .source("FAA NAS Archive (captured " + row.getCapturedAt() + ")")
                    .checkedAt(row.getCapturedAt())
                    .commercialImpact(row.isCommercialImpact())
                    .classification(row.getClassification())
                    .build());
        }
        return List.copyOf(deduped.values());
    }

    private static String nonNullOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
