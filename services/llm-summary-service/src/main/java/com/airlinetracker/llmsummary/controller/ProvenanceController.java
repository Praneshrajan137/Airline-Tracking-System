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
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Exposes cryptographic public key, zero-trust receipt verification, direct audit, and NAS archive persistence. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProvenanceController {
    private final EvidenceSigner evidenceSigner;
    private final CanonicalJsonHasher hasher;
    private final SummaryService summaryService;
    private final NasArchiveService nasArchiveService;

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
    public Map<String, Integer> ingestNasArchive(@RequestBody NasArchiveIngestRequest request) {
        int stored = nasArchiveService.archiveSnapshot(
                request.rawXmlSha256(), request.capturedAt(), request.programs());
        return Map.of("stored", stored);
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
