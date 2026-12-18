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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates deterministic disruption evaluation, append-only hash-chained Ed25519
 * evidence persistence, fail-closed LLM claim grounding, and SSE notifications.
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
    private final EvidenceSigner evidenceSigner;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public SummaryService(
            OpenAIClient openAIClient,
            FlightSummaryRepository repository,
            EvidenceSnapshotRepository evidenceRepository,
            DisruptionRuleEngine ruleEngine,
            CanonicalJsonHasher hasher,
            EvidenceStreamRegistry streamRegistry,
            EvidenceSigner evidenceSigner,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider) {
        this(openAIClient, repository, evidenceRepository, ruleEngine, hasher,
                streamRegistry, evidenceSigner,
                transactionTemplateProvider != null ? transactionTemplateProvider.getIfAvailable() : null);
    }

    public SummaryService(
            OpenAIClient openAIClient,
            FlightSummaryRepository repository,
            EvidenceSnapshotRepository evidenceRepository,
            DisruptionRuleEngine ruleEngine,
            CanonicalJsonHasher hasher,
            EvidenceStreamRegistry streamRegistry,
            EvidenceSigner evidenceSigner) {
        this(openAIClient, repository, evidenceRepository, ruleEngine, hasher,
                streamRegistry, evidenceSigner, (TransactionTemplate) null);
    }

    public SummaryService(
            OpenAIClient openAIClient,
            FlightSummaryRepository repository,
            EvidenceSnapshotRepository evidenceRepository,
            DisruptionRuleEngine ruleEngine,
            CanonicalJsonHasher hasher,
            EvidenceStreamRegistry streamRegistry,
            EvidenceSigner evidenceSigner,
            TransactionTemplate transactionTemplate) {
        this.openAIClient = openAIClient;
        this.repository = repository;
        this.evidenceRepository = evidenceRepository;
        this.ruleEngine = ruleEngine;
        this.hasher = hasher;
        this.streamRegistry = streamRegistry;
        this.evidenceSigner = evidenceSigner;
        this.transactionTemplate = transactionTemplate;
    }

    /** Convenience constructor preserving compatibility with existing 6-arg tests. */
    public SummaryService(
            OpenAIClient openAIClient,
            FlightSummaryRepository repository,
            EvidenceSnapshotRepository evidenceRepository,
            DisruptionRuleEngine ruleEngine,
            CanonicalJsonHasher hasher,
            EvidenceStreamRegistry streamRegistry) {
        this(openAIClient, repository, evidenceRepository, ruleEngine, hasher, streamRegistry, new EvidenceSigner());
    }

    /** Convenience constructor for isolated unit tests focusing on summary persistence. */
    public SummaryService(OpenAIClient openAIClient, FlightSummaryRepository repository) {
        this(openAIClient, repository, null, new DisruptionRuleEngine(),
                new CanonicalJsonHasher(), new EvidenceStreamRegistry(), new EvidenceSigner());
    }

    public void processTelemetryEvent(DisruptionTelemetryEvent event) {
        FlightData flightData = event.getFlight();
        log.debug("Processing telemetry event for {} ({})", flightData.getIdent(), flightData.getFaFlightId());

        Optional<FlightSummary> existingSummary = repository.findByFaFlightId(flightData.getFaFlightId());
        Optional<EvidenceSnapshot> previousSnapshot = evidenceRepository != null
                ? evidenceRepository.findFirstByFaFlightIdOrderBySequenceNoDesc(flightData.getFaFlightId())
                : Optional.empty();

        if (isDuplicateUnchangedEvent(existingSummary, previousSnapshot, flightData, event.getAirlineNoticeText())) {
            log.debug("Skipping duplicate event for unchanged flight instance {}", flightData.getFaFlightId());
            return;
        }

        if (evidenceRepository == null) {
            String summaryText = openAIClient.generateSummary(flightData);
            inTransaction(() -> saveSummaryRecord(repository.findByFaFlightId(flightData.getFaFlightId()), flightData, summaryText));
            return;
        }

        persistAndBroadcast(event);
    }

    /**
     * Synchronous audit entrypoint (used by $0-key Direct Audit and verified B2B callers).
     * Executes OpenAI network I/O outside any DB transaction to prevent HikariCP pool exhaustion.
     */
    public EvidenceReceipt processDirectAudit(DisruptionTelemetryEvent event) {
        FlightData flightData = event.getFlight();
        if (flightData.getCheckedAt() == null) {
            flightData.setCheckedAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        }
        if (flightData.getFaFlightId() == null || flightData.getFaFlightId().isBlank()) {
            flightData.setFaFlightId(flightData.getIdent() + "-DIRECT-" + Instant.now().toEpochMilli());
        }
        return persistAndBroadcast(event);
    }

    private EvidenceReceipt persistAndBroadcast(DisruptionTelemetryEvent event) {
        FlightData flightData = event.getFlight();
        if (flightData.getCheckedAt() != null) {
            flightData.setCheckedAt(flightData.getCheckedAt().truncatedTo(ChronoUnit.MILLIS));
        }
        if (event.getEventCreatedAt() != null) {
            event.setEventCreatedAt(event.getEventCreatedAt().truncatedTo(ChronoUnit.MILLIS));
        }
        RuleEvaluation evaluation = ruleEngine.evaluate(event);
        CanonicalJsonHasher.CanonicalEvidence canonical =
                hasher.hashEvidence(event, evaluation, flightData.getCheckedAt());

        // External LLM call runs strictly outside DB transaction boundaries.
        GroundedBrief brief = openAIClient.generateGroundedBrief(event, evaluation);
        String briefJson = hasher.toJson(brief);
        String briefHash = CanonicalJsonHasher.sha256Hex(briefJson);
        String telemetryJson = hasher.toJson(event);
        String ruleEvalJson = hasher.toJson(evaluation);

        EvidenceReceipt receipt = inTransaction(() -> {
            Optional<FlightSummary> existingSummary = repository.findByFaFlightId(flightData.getFaFlightId());
            Optional<EvidenceSnapshot> previousSnapshot = evidenceRepository != null
                    ? evidenceRepository.findFirstByFaFlightIdOrderBySequenceNoDesc(flightData.getFaFlightId())
                    : Optional.empty();
            FlightSummary savedSummary = saveSummaryRecord(existingSummary, flightData, brief.getPlainSummary());

            long sequenceNo = previousSnapshot.map(prev -> prev.getSequenceNo() + 1L).orElse(1L);
            String previousHash = previousSnapshot.map(EvidenceSnapshot::getEvidenceHash)
                    .orElse(EvidenceSigner.GENESIS_HASH);
            String snapshotId = UUID.randomUUID().toString();
            String signature = evidenceSigner.signEnvelopeV3(
                    snapshotId, sequenceNo, previousHash, canonical.sha256Hex(), briefHash, evaluation.getRuleVersion());

            EvidenceSnapshot snapshot = EvidenceSnapshot.builder()
                    .snapshotId(snapshotId)
                    .ident(flightData.getIdent())
                    .faFlightId(flightData.getFaFlightId())
                    .sequenceNo(sequenceNo)
                    .previousEvidenceHash(previousHash)
                    .evidenceHash(canonical.sha256Hex())
                    .hashAlgorithm("SHA-256")
                    .ed25519Signature(signature)
                    .signerKeyId(evidenceSigner.getSignerKeyId())
                    .publicKeyPem(evidenceSigner.getPublicKeyPem())
                    .verificationStatus(brief.getVerificationStatus())
                    .canonicalPayloadJson(canonical.canonicalPayloadJson())
                    .telemetryJson(telemetryJson)
                    .ruleEvaluationJson(ruleEvalJson)
                    .briefJson(briefJson)
                    .envelopeVersion(EvidenceSigner.ENVELOPE_V3)
                    .briefHash(briefHash)
                    .sourceCheckedAt(flightData.getCheckedAt())
                    .generatedAt(savedSummary.getGeneratedAt())
                    .build();

            EvidenceSnapshot savedSnapshot = evidenceRepository.saveAndFlush(snapshot);
            return toReceipt(savedSnapshot);
        });

        streamRegistry.publish(receipt);
        log.info("Appended signed v3 evidence seq={} hash={} briefHash={} for {}",
                receipt.getSequenceNo(), receipt.getEvidenceHash(), briefHash, flightData.getFaFlightId());
        return receipt;
    }

    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> work.get());
        }
        return work.get();
    }

    private boolean isDuplicateUnchangedEvent(
            Optional<FlightSummary> existingSummary,
            Optional<EvidenceSnapshot> previousSnapshot,
            FlightData flightData,
            String incomingNotice) {
        if (existingSummary.isEmpty()
                || flightData.getCheckedAt() == null
                || existingSummary.get().getSourceCheckedAt() == null
                || flightData.getCheckedAt().truncatedTo(ChronoUnit.MILLIS)
                        .isAfter(existingSummary.get().getSourceCheckedAt().truncatedTo(ChronoUnit.MILLIS))) {
            return false;
        }
        if (previousSnapshot.isEmpty()) {
            return incomingNotice == null || incomingNotice.isBlank();
        }
        try {
            DisruptionTelemetryEvent prevEvent = hasher.fromJson(
                    previousSnapshot.get().getTelemetryJson(), DisruptionTelemetryEvent.class);
            String prevNotice = normalizeBlank(prevEvent != null ? prevEvent.getAirlineNoticeText() : null);
            String nextNotice = normalizeBlank(incomingNotice);
            return Objects.equals(prevNotice, nextNotice);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static String normalizeBlank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Legacy helper delegating bare FlightData events into the telemetry pipeline. */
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
        return evidenceRepository.findFirstByFaFlightIdOrderBySequenceNoDesc(faFlightId).map(this::toReceipt);
    }

    public List<EvidenceReceipt> getEvidenceHistoryByFaFlightId(String faFlightId) {
        if (evidenceRepository == null) return List.of();
        return evidenceRepository.findAllByFaFlightIdOrderBySequenceNoAsc(faFlightId)
                .stream()
                .map(this::toReceipt)
                .toList();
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
                .snapshotId(snapshot.getSnapshotId())
                .sequenceNo(snapshot.getSequenceNo())
                .previousEvidenceHash(snapshot.getPreviousEvidenceHash())
                .ed25519Signature(snapshot.getEd25519Signature())
                .signerKeyId(snapshot.getSignerKeyId())
                .publicKeyPem(snapshot.getPublicKeyPem())
                .envelopeVersion(snapshot.getEnvelopeVersion())
                .briefHash(snapshot.getBriefHash())
                .build();
    }
}
