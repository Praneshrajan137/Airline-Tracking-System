package com.airlinetracker.flightdata.service;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.flightdata.client.FaaNasStatusClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Periodically archives ephemeral FAA NAS XML snapshots (including 0-program clear-sky heartbeats)
 * into durable provenance storage and retrieves archived programs/coverage for historical flight windows.
 */
@Slf4j
@Service
public class TelemetryArchiveService {
    private final FaaNasStatusClient nasClient;
    private final RestClient restClient;
    private final boolean archiveEnabled;
    private final String archiveInternalToken;

    public record ArchiveIngestPayload(String rawXmlSha256, Instant capturedAt, List<NasDelayProgram> programs) {}

    @Autowired
    public TelemetryArchiveService(
            FaaNasStatusClient nasClient,
            @Value("${summary.service.base-url:http://localhost:8082}") String summaryBaseUrl,
            @Value("${telemetry.archive.enabled:false}") boolean archiveEnabled,
            @Value("${archive.internal-token:}") String archiveInternalToken) {
        this(nasClient, RestClient.builder().baseUrl(summaryBaseUrl.replaceAll("/+$", "")).build(),
                archiveEnabled, archiveInternalToken);
    }

    public TelemetryArchiveService(FaaNasStatusClient nasClient, RestClient restClient, boolean archiveEnabled) {
        this(nasClient, restClient, archiveEnabled, "");
    }

    public TelemetryArchiveService(
            FaaNasStatusClient nasClient,
            RestClient restClient,
            boolean archiveEnabled,
            String archiveInternalToken) {
        this.nasClient = nasClient;
        this.restClient = restClient;
        this.archiveEnabled = archiveEnabled;
        this.archiveInternalToken = archiveInternalToken == null ? "" : archiveInternalToken.trim();
    }

    @Scheduled(fixedDelayString = "${telemetry.archive.interval-ms:300000}")
    public void capturePeriodicNasSnapshot() {
        if (!archiveEnabled) return;
        Optional<FaaNasStatusClient.RawNasSnapshot> snapshot = nasClient.fetchSnapshot();
        if (snapshot.isEmpty()) return;
        try {
            var payload = new ArchiveIngestPayload(
                    snapshot.get().rawXmlSha256(),
                    snapshot.get().fetchedAt(),
                    snapshot.get().allPrograms());
            var req = restClient.post()
                    .uri("/api/v1/archive/nas")
                    .contentType(MediaType.APPLICATION_JSON);
            if (!archiveInternalToken.isEmpty()) {
                req = req.header("X-Archive-Internal-Token", archiveInternalToken);
            }
            req.body(payload).retrieve().toBodilessEntity();
        } catch (Exception exception) {
            log.debug("Periodic FAA NAS archival skipped ({})", exception.getClass().getSimpleName());
        }
    }

    public boolean hasArchiveCoverage(Instant start, Instant end) {
        if (start == null || end == null) return false;
        try {
            Map<String, Object> result = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/v1/archive/nas/coverage")
                            .queryParam("start", start.toString())
                            .queryParam("end", end.toString())
                            .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});
            return result != null && Boolean.TRUE.equals(result.get("covered"));
        } catch (Exception exception) {
            log.debug("Historical NAS coverage lookup failed ({})", exception.getClass().getSimpleName());
            return false;
        }
    }

    public List<NasDelayProgram> queryArchivedPrograms(
            String originCode, String destCode, Instant start, Instant end) {
        if (start == null || end == null) return List.of();
        List<String> lids = new ArrayList<>();
        String origLid = AirportCatalog.toFaaLid(originCode);
        String destLid = AirportCatalog.toFaaLid(destCode);
        if (!origLid.isBlank() && AirportCatalog.isUsFaaCovered(originCode)) lids.add(origLid);
        if (!destLid.isBlank() && !destLid.equals(origLid) && AirportCatalog.isUsFaaCovered(destCode)) lids.add(destLid);
        if (lids.isEmpty()) return List.of();

        try {
            List<NasDelayProgram> result = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/v1/archive/nas")
                            .queryParam("airports", String.join(",", lids))
                            .queryParam("start", start.toString())
                            .queryParam("end", end.toString())
                            .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<NasDelayProgram>>() {});
            return result != null ? result : List.of();
        } catch (Exception exception) {
            log.debug("Historical NAS archive lookup skipped ({})", exception.getClass().getSimpleName());
            return List.of();
        }
    }
}
