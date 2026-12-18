package com.airlinetracker.flightdata.controller;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.CorroborationRequest;
import com.airlinetracker.contracts.CorroborationResponse;
import com.airlinetracker.contracts.DirectAuditRequest;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.flightdata.service.FlightDataService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

/**
 * Edge controller for zero-paid-key direct open-telemetry disruption audits,
 * B2B ClaimTech corroboration, and cryptographic Ed25519 receipt verification.
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class ProvenanceEdgeController {
    private final FlightDataService flightDataService;
    private final RestClient restClient;
    private final boolean demoMode;
    private final String b2bApiKey;
    private final boolean requireB2bApiKey;

    @Autowired
    public ProvenanceEdgeController(
            FlightDataService flightDataService,
            @Value("${summary.service.base-url:http://localhost:8082}") String summaryBaseUrl,
            @Value("${demo.enabled:false}") boolean demoMode,
            @Value("${b2b.api-key:}") String b2bApiKey,
            @Value("${b2b.require-api-key:false}") boolean requireB2bApiKey) {
        this.flightDataService = flightDataService;
        this.restClient = RestClient.builder().baseUrl(summaryBaseUrl.replaceAll("/+$", "")).build();
        this.demoMode = demoMode;
        this.b2bApiKey = b2bApiKey == null ? "" : b2bApiKey.trim();
        this.requireB2bApiKey = requireB2bApiKey;
    }

    public ProvenanceEdgeController(
            FlightDataService flightDataService,
            String summaryBaseUrl,
            boolean demoMode,
            String b2bApiKey) {
        this(flightDataService, summaryBaseUrl, demoMode, b2bApiKey, false);
    }

    public ProvenanceEdgeController(
            FlightDataService flightDataService,
            String summaryBaseUrl,
            boolean demoMode) {
        this(flightDataService, summaryBaseUrl, demoMode, "", false);
    }

    @GetMapping("/provenance/public-key")
    public ResponseEntity<byte[]> proxyPublicKey() {
        return forwardGet("/api/v1/provenance/public-key");
    }

    @PostMapping("/provenance/verify")
    public ResponseEntity<byte[]> proxyVerifyReceipt(@RequestBody String rawReceiptJson) {
        return forwardPost("/api/v1/provenance/verify", rawReceiptJson);
    }

    @PostMapping("/audit/direct")
    public ResponseEntity<byte[]> directAudit(@Valid @RequestBody DirectAuditRequest request) {
        DisruptionTelemetryEvent event = buildDirectEvent(request);
        return forwardPost("/api/v1/audit/direct", event);
    }

    @PostMapping("/corroborate")
    public ResponseEntity<?> corroborateClaim(
            @RequestHeader(value = "X-FlightTruth-B2B-Key", required = false) String suppliedKey,
            @Valid @RequestBody CorroborationRequest request) {
        if (requireB2bApiKey && b2bApiKey.isEmpty()) {
            return ResponseEntity.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"status\":503,\"error\":\"B2B endpoint disabled\",\"message\":\"B2B_API_KEY must be configured in production before /api/v1/corroborate accepts requests.\"}");
        }
        if (!b2bApiKey.isEmpty() && !constantTimeMatches(b2bApiKey, suppliedKey)) {
            return ResponseEntity.status(401)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Valid X-FlightTruth-B2B-Key header is required.\"}");
        }
        DisruptionTelemetryEvent event = buildDirectEvent(request.toDirectAuditRequest());
        try {
            EvidenceReceipt receipt = restClient.post()
                    .uri("/api/v1/audit/direct")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(event)
                    .retrieve()
                    .body(EvidenceReceipt.class);
            if (receipt == null) {
                return unavailableResponse();
            }
            RuleEvaluation eval = receipt.getRuleEvaluation();
            TelemetryCoverageFlags cov = receipt.getTelemetry() != null
                    ? receipt.getTelemetry().getCoverageFlags() : null;
            return ResponseEntity.ok(CorroborationResponse.builder()
                    .claimReferenceId(request.getClaimReferenceId())
                    .ident(receipt.getIdent())
                    .faFlightId(receipt.getFaFlightId())
                    .corroborationStatus(eval != null ? eval.getCorroborationStatus() : null)
                    .excuseConsistencySignal(eval != null ? eval.getExcuseConsistencySignal() : null)
                    .parsedExcuseCategory(eval != null ? eval.getParsedExcuseCategory() : null)
                    .peerTrafficSignal(eval != null ? eval.getPeerTrafficSignal() : null)
                    .knownHazardSignal(eval != null ? eval.getKnownHazardSignal() : null)
                    .eu261Signal(eval != null ? eval.getEu261Signal() : null)
                    .usDotSignal(eval != null ? eval.getUsDotSignal() : null)
                    .faaNasCoverage(cov != null ? cov.getFaaNasCoverage() : null)
                    .temporalAlignment(cov != null ? cov.getTemporalAlignment() : null)
                    .evidenceHash(receipt.getEvidenceHash())
                    .ed25519Signature(receipt.getEd25519Signature())
                    .signerKeyId(receipt.getSignerKeyId())
                    .receipt(receipt)
                    .build());
        } catch (HttpStatusCodeException exception) {
            return ResponseEntity.status(exception.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(exception.getResponseBodyAsByteArray());
        } catch (Exception exception) {
            return unavailableResponse();
        }
    }

    private DisruptionTelemetryEvent buildDirectEvent(DirectAuditRequest request) {
        String ident = request.getIdent().trim().toUpperCase(Locale.ROOT);
        String originIcao = AirportCatalog.toIcao(request.getOrigin());
        String destIcao = AirportCatalog.toIcao(request.getDestination());
        Optional<AirportCatalog.AirportInfo> originInfo = AirportCatalog.findByCode(originIcao);
        Optional<AirportCatalog.AirportInfo> destInfo = AirportCatalog.findByCode(destIcao);

        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        String faFlightId = ident + "-DIRECT-" + now.toEpochMilli();
        String status = request.getStatus() != null && !request.getStatus().isBlank()
                ? request.getStatus().trim()
                : "Delayed";

        FlightData flight = FlightData.builder()
                .faFlightId(faFlightId)
                .ident(ident)
                .status(status)
                .origin(originIcao)
                .originCity(originInfo.map(AirportCatalog.AirportInfo::city).orElse(null))
                .originName(originInfo.map(AirportCatalog.AirportInfo::name).orElse(null))
                .destination(destIcao)
                .destinationCity(destInfo.map(AirportCatalog.AirportInfo::city).orElse(null))
                .destinationName(destInfo.map(AirportCatalog.AirportInfo::name).orElse(null))
                .scheduledOut(request.getScheduledOut())
                .actualOut(request.getActualOut())
                .scheduledIn(request.getScheduledIn())
                .actualIn(request.getActualIn())
                .checkedAt(now)
                .dataSource(demoMode ? "Direct Demo Open-Telemetry Audit" : "Direct Open-Telemetry Audit (NOAA + FAA + adsb.lol ODbL-1.0)")
                .cacheStatus(demoMode ? "DEMO_FIXTURE" : "LIVE")
                .build();

        return flightDataService.buildTelemetryEvent(flight, request.getAirlineNotice());
    }

    private static boolean constantTimeMatches(String expected, String provided) {
        if (provided == null) return false;
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.trim().getBytes(StandardCharsets.UTF_8));
    }

    private ResponseEntity<byte[]> forwardGet(String path) {
        try {
            ResponseEntity<byte[]> upstream = restClient.get().uri(path).retrieve().toEntity(byte[].class);
            return ResponseEntity.status(upstream.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(upstream.getBody());
        } catch (HttpStatusCodeException exception) {
            return ResponseEntity.status(exception.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(exception.getResponseBodyAsByteArray());
        } catch (Exception exception) {
            return unavailableResponse();
        }
    }

    private ResponseEntity<byte[]> forwardPost(String path, Object body) {
        try {
            ResponseEntity<byte[]> upstream = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toEntity(byte[].class);
            return ResponseEntity.status(upstream.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(upstream.getBody());
        } catch (HttpStatusCodeException exception) {
            return ResponseEntity.status(exception.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(exception.getResponseBodyAsByteArray());
        } catch (Exception exception) {
            return unavailableResponse();
        }
    }

    private static ResponseEntity<byte[]> unavailableResponse() {
        return ResponseEntity.status(503)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\":503,\"error\":\"Provenance service unavailable\",\"message\":\"The verification service is temporarily unavailable.\"}".getBytes(StandardCharsets.UTF_8));
    }
}
