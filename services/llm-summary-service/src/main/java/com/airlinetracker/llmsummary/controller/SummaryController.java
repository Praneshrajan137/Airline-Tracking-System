package com.airlinetracker.llmsummary.controller;

import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.FlightSummaryResponse;
import com.airlinetracker.llmsummary.entity.FlightSummary;
import com.airlinetracker.llmsummary.service.EvidenceStreamRegistry;
import com.airlinetracker.llmsummary.service.SummaryService;
import jakarta.validation.constraints.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/flight")
@Validated
@Slf4j
public class SummaryController {
    private static final String FLIGHT_IDENT_PATTERN = "^[A-Za-z]{2,3}\\d{1,4}$";
    private final SummaryService summaryService;
    private final EvidenceStreamRegistry streamRegistry;

    @Autowired
    public SummaryController(SummaryService summaryService, EvidenceStreamRegistry streamRegistry) {
        this.summaryService = summaryService;
        this.streamRegistry = streamRegistry;
    }

    public SummaryController(SummaryService summaryService) {
        this(summaryService, new EvidenceStreamRegistry());
    }

    /** Exact lookup used by the client after a traveler selects a dated instance. */
    @GetMapping("/{ident}/summary/{faFlightId}")
    public ResponseEntity<?> getSummaryForFlight(
            @PathVariable @Pattern(regexp = FLIGHT_IDENT_PATTERN) String ident,
            @PathVariable String faFlightId,
            @RequestParam(required = false) Long afterSeq) {
        Optional<FlightSummary> summary = summaryService.getFlightSummaryByFaFlightId(faFlightId);
        if (summary.isEmpty() || !summary.get().getIdent().equalsIgnoreCase(ident)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Summary not ready", "message", "A summary for this flight instance is not available yet."));
        }
        Optional<EvidenceReceipt> receipt = summaryService.getEvidenceReceiptByFaFlightId(faFlightId);
        if (afterSeq != null && isNotAfterSequence(receipt.orElse(null), afterSeq)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Summary not ready", "message", "Updated audit brief is still being processed."));
        }
        return ResponseEntity.ok(toResponse(summary.get(), receipt.orElse(null)));
    }

    /** Immutable SHA-256 + Ed25519 signed evidence receipt endpoint (latest in chain). */
    @GetMapping("/{ident}/evidence/{faFlightId}")
    public ResponseEntity<?> getEvidenceForFlight(
            @PathVariable @Pattern(regexp = FLIGHT_IDENT_PATTERN) String ident,
            @PathVariable String faFlightId) {
        Optional<EvidenceReceipt> receipt = summaryService.getEvidenceReceiptByFaFlightId(faFlightId);
        if (receipt.isEmpty() || !receipt.get().getIdent().equalsIgnoreCase(ident)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Evidence not ready", "message", "Verified evidence for this flight instance is not available yet."));
        }
        return ResponseEntity.ok(receipt.get());
    }

    /** Append-only evidence chain history for a flight instance. */
    @GetMapping("/{ident}/evidence/{faFlightId}/history")
    public ResponseEntity<?> getEvidenceHistoryForFlight(
            @PathVariable @Pattern(regexp = FLIGHT_IDENT_PATTERN) String ident,
            @PathVariable String faFlightId) {
        List<EvidenceReceipt> history = summaryService.getEvidenceHistoryByFaFlightId(faFlightId).stream()
                .filter(receipt -> receipt.getIdent().equalsIgnoreCase(ident))
                .toList();
        if (history.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Evidence not ready", "message", "No evidence snapshots recorded yet for this flight instance."));
        }
        return ResponseEntity.ok(history);
    }

    /** Live SSE stream emitting the verified SHA-256 evidence receipt as soon as processing completes. */
    @GetMapping(value = "/{ident}/evidence/{faFlightId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvidenceForFlight(
            @PathVariable @Pattern(regexp = FLIGHT_IDENT_PATTERN) String ident,
            @PathVariable String faFlightId,
            @RequestParam(required = false) Long afterSeq) {
        Optional<EvidenceReceipt> existing = summaryService.getEvidenceReceiptByFaFlightId(faFlightId);
        if (existing.isPresent() && existing.get().getIdent().equalsIgnoreCase(ident)
                && (afterSeq == null || !isNotAfterSequence(existing.get(), afterSeq))) {
            SseEmitter immediate = new SseEmitter(5_000L);
            try {
                immediate.send(SseEmitter.event().name("evidence").data(existing.get()));
                immediate.complete();
            } catch (IOException ignored) {
                immediate.complete();
            }
            return immediate;
        }
        return streamRegistry.register(faFlightId, 25_000L);
    }

    private static boolean isNotAfterSequence(EvidenceReceipt receipt, long afterSeq) {
        return receipt == null || receipt.getSequenceNo() == null || receipt.getSequenceNo() <= afterSeq;
    }

    /** Legacy lookup succeeds only when there is exactly one known instance. */
    @GetMapping("/{ident}/summary")
    public ResponseEntity<?> getSummary(@PathVariable @Pattern(regexp = FLIGHT_IDENT_PATTERN) String ident) {
        List<FlightSummary> summaries = summaryService.getFlightSummariesByIdent(ident.toUpperCase());
        if (summaries.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Summary not ready", "message", "A summary for this flight is not available yet."));
        }
        if (summaries.size() > 1) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Flight instance required", "message", "Select a dated flight instance to retrieve its summary."));
        }
        FlightSummary summary = summaries.get(0);
        Optional<EvidenceReceipt> receipt = summaryService.getEvidenceReceiptByFaFlightId(summary.getFaFlightId());
        return ResponseEntity.ok(toResponse(summary, receipt.orElse(null)));
    }

    private FlightSummaryResponse toResponse(FlightSummary summary, EvidenceReceipt receipt) {
        return FlightSummaryResponse.builder()
                .ident(summary.getIdent())
                .faFlightId(summary.getFaFlightId())
                .summaryText(summary.getSummaryText())
                .generatedAt(summary.getGeneratedAt())
                .evidenceHash(receipt != null ? receipt.getEvidenceHash() : null)
                .verificationStatus(receipt != null && receipt.getBrief() != null
                        ? receipt.getBrief().getVerificationStatus()
                        : null)
                .build();
    }
}
