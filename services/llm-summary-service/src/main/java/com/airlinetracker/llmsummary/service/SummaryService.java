package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.GroundedBrief;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.llmsummary.client.OpenAIClient;
import com.airlinetracker.llmsummary.entity.EvidenceSnapshot;
import com.airlinetracker.llmsummary.entity.FlightSummary;
import com.airlinetracker.llmsummary.repository.EvidenceSnapshotRepository;
import com.airlinetracker.llmsummary.repository.FlightSummaryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Orchestrates deterministic disruption evaluation, SHA-256 evidence persistence,
 * fail-closed LLM claim grounding, and SSE notifications.
 */
@Service
@Slf4j
public class SummaryService {

    private final OpenAIClient openAIClient;
    private final FlightSummaryRepository repository;
    private final EvidenceSnapshotRepository evidenceRepository;
    private final DisruptionRuleEngine ruleEngine;
    private final CanonicalJsonHasher hasher;
    private final EvidenceStreamRegistry streamRegistry;

    @Autowired
    public SummaryService(
            OpenAIClient openAIClient,
            FlightSummaryRepository repository,
            EvidenceSnapshotRepository evidenceRepository,
            DisruptionRuleEngine ruleEngine,
            CanonicalJsonHasher hasher,
            EvidenceStreamRegistry streamRegistry) {
        this.openAIClient = openAIClient;
        this.repository = repository;
        this.evidenceRepository = evidenceRepository;
        this.ruleEngine = ruleEngine;
        this.hasher = hasher;
        this.streamRegistry = streamRegistry;
    }

    /** Convenience constructor for isolated unit tests focusing on summary persistence. */
    public SummaryService(OpenAIClient openAIClient, FlightSummaryRepository repository) {
        this(openAIClient, repository, null, new DisruptionRuleEngine(),
                new CanonicalJsonHasher(), new EvidenceStreamRegistry());
    }

    @Transactional
    public void processTelemetryEvent(DisruptionTelemetryEvent event) {
        FlightData flightData = event.getFlight();
        log.debug("Processing telemetry event for {} ({})", flightData.getIdent(), flightData.getFaFlightId());

        Optional<FlightSummary> existingSummary = repository.findByFaFlightId(flightData.getFaFlightId());
        if (existingSummary.isPresent()
                && flightData.getCheckedAt() != null
                && existingSummary.get().getSourceCheckedAt() != null
                && !flightData.getCheckedAt().isAfter(existingSummary.get().getSourceCheckedAt())) {
            log.debug("Skipping duplicate event for unchanged flight instance {}", flightData.getFaFlightId());
            return;
        }

        if (evidenceRepository == null) {
            String summaryText = openAIClient.generateSummary(flightData);
            saveSummaryRecord(existingSummary, flightData, summaryText);
            return;
        }

        RuleEvaluation evaluation = ruleEngine.evaluate(event);
        CanonicalJsonHasher.CanonicalEvidence canonical =
                hasher.hashEvidence(event, evaluation, flightData.getCheckedAt());
        GroundedBrief brief = openAIClient.generateGroundedBrief(event, evaluation);

        FlightSummary savedSummary = saveSummaryRecord(existingSummary, flightData, brief.getPlainSummary());
        EvidenceSnapshot snapshot = evidenceRepository.findByFaFlightId(flightData.getFaFlightId())
                .orElseGet(EvidenceSnapshot::new);
        snapshot.setIdent(flightData.getIdent());
        snapshot.setFaFlightId(flightData.getFaFlightId());
        snapshot.setEvidenceHash(canonical.sha256Hex());
        snapshot.setHashAlgorithm("SHA-256");
        snapshot.setVerificationStatus(brief.getVerificationStatus());
        snapshot.setCanonicalPayloadJson(canonical.canonicalPayloadJson());
        snapshot.setTelemetryJson(hasher.toJson(event));
        snapshot.setRuleEvaluationJson(hasher.toJson(evaluation));
        snapshot.setBriefJson(hasher.toJson(brief));
        snapshot.setSourceCheckedAt(flightData.getCheckedAt());
        snapshot.setGeneratedAt(savedSummary.getGeneratedAt());
        EvidenceSnapshot savedSnapshot = evidenceRepository.saveAndFlush(snapshot);

        streamRegistry.publish(toReceipt(savedSnapshot));
        log.info("Saved verified SHA-256 evidence {} for {}", savedSnapshot.getEvidenceHash(), flightData.getFaFlightId());
    }

    /** Legacy helper delegating bare FlightData events into the telemetry pipeline. */
    @Transactional
    public void processFlightData(FlightData flightData) {
        if (evidenceRepository == null) {
            Optional<FlightSummary> existingSummary = repository.findByFaFlightId(flightData.getFaFlightId());
            if (existingSummary.isPresent()
                    && flightData.getCheckedAt() != null
                    && existingSummary.get().getSourceCheckedAt() != null
                    && !flightData.getCheckedAt().isAfter(existingSummary.get().getSourceCheckedAt())) {
                return;
            }
            String summaryText = openAIClient.generateSummary(flightData);
            saveSummaryRecord(existingSummary, flightData, summaryText);
            return;
        }
        processTelemetryEvent(DisruptionTelemetryEvent.builder()
                .flight(flightData)
                .nasPrograms(List.of())
                .eventCreatedAt(flightData.getCheckedAt())
                .build());
    }

    public Optional<EvidenceReceipt> getEvidenceReceiptByFaFlightId(String faFlightId) {
        if (evidenceRepository == null) return Optional.empty();
        return evidenceRepository.findByFaFlightId(faFlightId).map(this::toReceipt);
    }

    public Optional<String> getSummaryByIdent(String ident) {
        return repository.findFirstByIdentOrderByGeneratedAtDesc(ident)
                .map(FlightSummary::getSummaryText);
    }

    public Optional<FlightSummary> getFlightSummaryByIdent(String ident) {
        return repository.findFirstByIdentOrderByGeneratedAtDesc(ident);
    }

    public Optional<FlightSummary> getFlightSummaryByFaFlightId(String faFlightId) {
        return repository.findByFaFlightId(faFlightId);
    }

    public List<FlightSummary> getFlightSummariesByIdent(String ident) {
        return repository.findAllByIdentOrderByGeneratedAtDesc(ident);
    }

    private FlightSummary saveSummaryRecord(
            Optional<FlightSummary> existingSummary,
            FlightData flightData,
            String summaryText) {
        FlightSummary flightSummary;
        if (existingSummary.isPresent()) {
            flightSummary = existingSummary.get();
            flightSummary.setSummaryText(summaryText);
            flightSummary.setSourceCheckedAt(flightData.getCheckedAt());
        } else {
            flightSummary = FlightSummary.builder()
                    .ident(flightData.getIdent())
                    .faFlightId(flightData.getFaFlightId())
                    .summaryText(summaryText)
                    .sourceCheckedAt(flightData.getCheckedAt())
                    .build();
        }
        return repository.saveAndFlush(flightSummary);
    }

    private EvidenceReceipt toReceipt(EvidenceSnapshot snapshot) {
        return EvidenceReceipt.builder()
                .ident(snapshot.getIdent())
                .faFlightId(snapshot.getFaFlightId())
                .evidenceHash(snapshot.getEvidenceHash())
                .hashAlgorithm(snapshot.getHashAlgorithm())
                .sourceCheckedAt(snapshot.getSourceCheckedAt())
                .generatedAt(snapshot.getGeneratedAt())
                .telemetry(hasher.fromJson(snapshot.getTelemetryJson(), DisruptionTelemetryEvent.class))
                .ruleEvaluation(hasher.fromJson(snapshot.getRuleEvaluationJson(), RuleEvaluation.class))
                .brief(hasher.fromJson(snapshot.getBriefJson(), GroundedBrief.class))
                .canonicalPayloadJson(snapshot.getCanonicalPayloadJson())
                .build();
    }
}
