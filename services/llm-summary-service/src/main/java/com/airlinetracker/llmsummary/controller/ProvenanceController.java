package com.airlinetracker.llmsummary.controller;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.ProvenanceVerificationResult;
import com.airlinetracker.llmsummary.service.CanonicalJsonHasher;
import com.airlinetracker.llmsummary.service.EvidenceSigner;
import com.airlinetracker.llmsummary.service.NasArchiveService;
import com.airlinetracker.llmsummary.service.SummaryService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Exposes cryptographic public key, zero-trust receipt verification, direct audit, and NAS archive persistence. */
@RestController
@RequestMapping("/api/v1")
public class ProvenanceController {
    private final EvidenceSigner evidenceSigner;
    private final CanonicalJsonHasher hasher;
    private final SummaryService summaryService;
    private final NasArchiveService nasArchiveService;
    private final String archiveInternalToken;
    private final boolean requireArchiveInternalToken;

    @Autowired
    public ProvenanceController(
            EvidenceSigner evidenceSigner,
            CanonicalJsonHasher hasher,
            SummaryService summaryService,
            NasArchiveService nasArchiveService,
            @Value("${archive.internal-token:}") String archiveInternalToken,
            @Value("${archive.require-internal-token:false}") boolean requireArchiveInternalToken) {
        this.evidenceSigner = evidenceSigner;
        this.hasher = hasher;
        this.summaryService = summaryService;
        this.nasArchiveService = nasArchiveService;
        this.archiveInternalToken = archiveInternalToken == null ? "" : archiveInternalToken.trim();
        this.requireArchiveInternalToken = requireArchiveInternalToken;
    }

    public ProvenanceController(
            EvidenceSigner evidenceSigner,
            CanonicalJsonHasher hasher,
            SummaryService summaryService,
            NasArchiveService nasArchiveService) {
        this(evidenceSigner, hasher, summaryService, nasArchiveService, "", false);
    }

    public record NasArchiveIngestRequest(String rawXmlSha256, Instant capturedAt, List<NasDelayProgram> programs) {}

    @GetMapping("/provenance/public-key")
    public Map<String, String> getPublicKey() {
        return Map.of(
                "algorithm", "Ed25519",
                "signer_key_id", evidenceSigner.getSignerKeyId(),
                "public_key_pem", evidenceSigner.getPublicKeyPem()
        );
    }

    @PostMapping("/provenance/verify")
    public ResponseEntity<ProvenanceVerificationResult> verifyReceipt(@RequestBody EvidenceReceipt receipt) {
        return ResponseEntity.ok(evidenceSigner.verifyReceipt(receipt, hasher));
    }

    @PostMapping("/audit/direct")
    public ResponseEntity<EvidenceReceipt> directAudit(@Valid @RequestBody DisruptionTelemetryEvent event) {
        return ResponseEntity.ok(summaryService.processDirectAudit(event));
    }

    @PostMapping("/archive/nas")
    public ResponseEntity<Map<String, Object>> ingestNasArchive(
            @RequestHeader(value = "X-Archive-Internal-Token", required = false) String suppliedToken,
            @RequestBody NasArchiveIngestRequest request) {
        if (requireArchiveInternalToken && archiveInternalToken.isEmpty()) {
            return ResponseEntity.status(503).body(Map.of(
                    "status", 503,
                    "error", "ARCHIVE_INTERNAL_TOKEN must be configured in production before /api/v1/archive/nas accepts writes."));
        }
        if (!archiveInternalToken.isEmpty() && !constantTimeMatches(archiveInternalToken, suppliedToken)) {
            return ResponseEntity.status(401).body(Map.of(
                    "status", 401,
                    "error", "Valid X-Archive-Internal-Token header required."));
        }
        int stored = nasArchiveService.archiveSnapshot(
                request.rawXmlSha256(), request.capturedAt(), request.programs());
        return ResponseEntity.ok(Map.of("stored", stored));
    }

    private static boolean constantTimeMatches(String expected, String provided) {
        if (provided == null) return false;
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.trim().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/archive/nas")
    public List<NasDelayProgram> queryNasArchive(
            @RequestParam List<String> airports,
            @RequestParam Instant start,
            @RequestParam Instant end) {
        return nasArchiveService.queryWindow(airports, start, end);
    }

    @GetMapping("/archive/nas/coverage")
    public Map<String, Object> queryNasArchiveCoverage(
            @RequestParam Instant start,
            @RequestParam Instant end) {
        long heartbeats = nasArchiveService.countHeartbeats(start, end);
        return Map.of(
                "covered", heartbeats > 0L,
                "heartbeat_count", heartbeats
        );
    }
}
