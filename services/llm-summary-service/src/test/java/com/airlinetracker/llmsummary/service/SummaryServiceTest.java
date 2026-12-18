package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.GroundedBrief;
import com.airlinetracker.llmsummary.client.OpenAIClient;
import com.airlinetracker.llmsummary.entity.EvidenceSnapshot;
import com.airlinetracker.llmsummary.entity.FlightSummary;
import com.airlinetracker.llmsummary.repository.EvidenceSnapshotRepository;
import com.airlinetracker.llmsummary.repository.FlightSummaryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * TDD Test for SummaryService.
 * Tests the orchestration between OpenAI Client and Repository.
 *
 * RED Phase: This test will fail until SummaryService is implemented.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SummaryService Tests")
class SummaryServiceTest {

    @Mock
    private OpenAIClient openAIClient;

    @Mock
    private FlightSummaryRepository repository;

    private SummaryService summaryService;

    private FlightData testFlightData;

    @BeforeEach
    void setUp() {
        summaryService = new SummaryService(openAIClient, repository);
        testFlightData = FlightData.builder()
                .ident("UAL123")
                .faFlightId("UAL123-1234567890-1-0")
                .status("En-Route / In Flight")
                .scheduledOut(Instant.parse("2025-11-10T09:00:00Z"))
                .actualOut(Instant.parse("2025-11-10T10:00:00Z"))
                .scheduledIn(Instant.parse("2025-11-10T14:00:00Z"))
                .actualIn(null)
                .origin("KORD")
                .destination("KLAX")
                .aircraftType("B738")
                .latitude(39.8283)
                .longitude(-98.5795)
                .altitude(35000)
                .groundspeed(450)
                .build();
    }

    @Test
    @DisplayName("Should process flight data and generate summary")
    void testProcessFlightData_Success() {
        // Given: Mock OpenAI response and repository save
        String expectedSummary = "United Flight 123 is en route from Chicago to Los Angeles.";
        when(openAIClient.generateSummary(any(FlightData.class))).thenReturn(expectedSummary);
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(invocation -> {
            FlightSummary summary = invocation.getArgument(0);
            summary.setId(1L);
            return summary;
        });

        // When: Processing flight data
        summaryService.processFlightData(testFlightData);

        // Then: Verify OpenAI client was called
        verify(openAIClient, times(1)).generateSummary(testFlightData);

        // Verify repository save was called with correct data
        ArgumentCaptor<FlightSummary> captor = ArgumentCaptor.forClass(FlightSummary.class);
        verify(repository, times(1)).saveAndFlush(captor.capture());

        FlightSummary savedSummary = captor.getValue();
        assertThat(savedSummary.getIdent()).isEqualTo("UAL123");
        assertThat(savedSummary.getFaFlightId()).isEqualTo("UAL123-1234567890-1-0");
        assertThat(savedSummary.getSummaryText()).isEqualTo(expectedSummary);
    }

    @Test
    @DisplayName("Should update existing summary if fa_flight_id already exists")
    void testProcessFlightData_UpdateExisting() {
        // Given: Existing summary in database
        FlightSummary existingSummary = FlightSummary.builder()
                .id(1L)
                .ident("UAL123")
                .faFlightId("UAL123-1234567890-1-0")
                .summaryText("Old summary")
                .generatedAt(Instant.now().minusSeconds(3600))
                .lastUpdatedAt(Instant.now().minusSeconds(3600))
                .build();

        String newSummary = "Updated summary for Flight 123.";

        when(repository.findByFaFlightId("UAL123-1234567890-1-0")).thenReturn(Optional.of(existingSummary));
        when(openAIClient.generateSummary(any(FlightData.class))).thenReturn(newSummary);
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // When: Processing the same flight data
        summaryService.processFlightData(testFlightData);

        // Then: Verify existing summary was updated, not created
        verify(repository, times(1)).findByFaFlightId("UAL123-1234567890-1-0");

        ArgumentCaptor<FlightSummary> captor = ArgumentCaptor.forClass(FlightSummary.class);
        verify(repository, times(1)).saveAndFlush(captor.capture());

        FlightSummary updatedSummary = captor.getValue();
        assertThat(updatedSummary.getId()).isEqualTo(1L); // Same ID
        assertThat(updatedSummary.getSummaryText()).isEqualTo(newSummary); // Updated text
    }

    @Test
    @DisplayName("Duplicate retry events do not call the summary provider again")
    void testProcessFlightData_DuplicateEventIsIdempotent() {
        Instant checkedAt = Instant.parse("2026-11-17T10:00:00Z");
        testFlightData.setCheckedAt(checkedAt);
        FlightSummary existing = FlightSummary.builder()
                .id(1L)
                .ident("UAL123")
                .faFlightId(testFlightData.getFaFlightId())
                .summaryText("Already generated")
                .sourceCheckedAt(checkedAt)
                .generatedAt(checkedAt)
                .lastUpdatedAt(checkedAt)
                .build();
        when(repository.findByFaFlightId(testFlightData.getFaFlightId())).thenReturn(Optional.of(existing));

        summaryService.processFlightData(testFlightData);

        verifyNoInteractions(openAIClient);
        verify(repository, never()).saveAndFlush(any(FlightSummary.class));
    }

    @Test
    @DisplayName("Should get latest summary by ident")
    void testGetSummaryByIdent_Success() {
        // Given: Summary exists in database
        FlightSummary existingSummary = FlightSummary.builder()
                .id(1L)
                .ident("UAL123")
                .faFlightId("UAL123-1234567890-1-0")
                .summaryText("Flight summary")
                .generatedAt(Instant.now())
                .lastUpdatedAt(Instant.now())
                .build();

        when(repository.findFirstByIdentOrderByGeneratedAtDesc("UAL123"))
                .thenReturn(Optional.of(existingSummary));

        // When: Getting summary by ident
        Optional<String> result = summaryService.getSummaryByIdent("UAL123");

        // Then: Should return the summary text
        assertThat(result).isPresent();
        assertThat(result.get()).isEqualTo("Flight summary");
        verify(repository, times(1)).findFirstByIdentOrderByGeneratedAtDesc("UAL123");
    }

    @Test
    @DisplayName("Should return empty when summary not found")
    void testGetSummaryByIdent_NotFound() {
        // Given: No summary in database
        when(repository.findFirstByIdentOrderByGeneratedAtDesc("NONEXISTENT"))
                .thenReturn(Optional.empty());

        // When: Getting summary for non-existent ident
        Optional<String> result = summaryService.getSummaryByIdent("NONEXISTENT");

        // Then: Should return empty
        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Exposes complete summaries and the full ident history")
    void testSummaryLookupsByInstanceAndIdent() {
        FlightSummary summary = FlightSummary.builder()
                .ident("UAL123")
                .faFlightId(testFlightData.getFaFlightId())
                .summaryText("Flight summary")
                .build();
        when(repository.findByFaFlightId(testFlightData.getFaFlightId())).thenReturn(Optional.of(summary));
        when(repository.findFirstByIdentOrderByGeneratedAtDesc("UAL123")).thenReturn(Optional.of(summary));
        when(repository.findAllByIdentOrderByGeneratedAtDesc("UAL123")).thenReturn(java.util.List.of(summary));

        assertThat(summaryService.getFlightSummaryByFaFlightId(testFlightData.getFaFlightId()))
                .contains(summary);
        assertThat(summaryService.getFlightSummaryByIdent("UAL123")).contains(summary);
        assertThat(summaryService.getFlightSummariesByIdent("UAL123")).containsExactly(summary);
    }

    @Test
    @DisplayName("Should handle OpenAI client errors gracefully")
    void testProcessFlightData_OpenAIError() {
        // Given: OpenAI client throws exception
        when(openAIClient.generateSummary(any(FlightData.class)))
                .thenThrow(new RuntimeException("OpenAI API failed"));

        // When/Then: Should propagate exception (or handle based on requirements)
        try {
            summaryService.processFlightData(testFlightData);
            // If we implement error handling, we'd verify it here
        } catch (RuntimeException e) {
            assertThat(e.getMessage()).contains("OpenAI API failed");
        }

        // Verify repository was NOT called when OpenAI fails
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("Should call repository with correct fa_flight_id")
    void testProcessFlightData_VerifyFaFlightId() {
        // Given: Mock responses
        when(openAIClient.generateSummary(any(FlightData.class)))
                .thenReturn("Summary");
        when(repository.findByFaFlightId(anyString())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // When: Processing flight data
        summaryService.processFlightData(testFlightData);

        // Then: Verify correct fa_flight_id was queried
        verify(repository, times(1)).findByFaFlightId("UAL123-1234567890-1-0");
    }

    @Test
    @DisplayName("Should evaluate rules, hash SHA-256 evidence, persist snapshot, and notify SSE")
    void testProcessTelemetryEvent_PersistsImmutableEvidenceSnapshot() {
        EvidenceSnapshotRepository evidenceRepo = mock(EvidenceSnapshotRepository.class);
        EvidenceStreamRegistry streamRegistry = new EvidenceStreamRegistry();
        SummaryService ledgerService = new SummaryService(
                openAIClient, repository, evidenceRepo,
                new DisruptionRuleEngine(), new CanonicalJsonHasher(), streamRegistry);

        when(repository.findByFaFlightId("UAL123-1234567890-1-0")).thenReturn(Optional.empty());
        when(evidenceRepo.findFirstByFaFlightIdOrderBySequenceNoDesc("UAL123-1234567890-1-0"))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(inv -> {
            FlightSummary s = inv.getArgument(0);
            s.setGeneratedAt(Instant.parse("2026-12-18T10:05:00Z"));
            return s;
        });
        when(evidenceRepo.saveAndFlush(any(EvidenceSnapshot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(openAIClient.generateGroundedBrief(any(), any())).thenReturn(GroundedBrief.builder()
                .headline("UAL123 En-Route")
                .plainSummary("UAL123 is en route.")
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .build());

        testFlightData.setCheckedAt(Instant.parse("2026-12-18T10:04:00Z"));
        ledgerService.processTelemetryEvent(DisruptionTelemetryEvent.builder().flight(testFlightData).build());

        ArgumentCaptor<EvidenceSnapshot> captor = ArgumentCaptor.forClass(EvidenceSnapshot.class);
        verify(evidenceRepo).saveAndFlush(captor.capture());
        EvidenceSnapshot saved = captor.getValue();
        assertThat(saved.getEvidenceHash()).hasSize(64);
        assertThat(saved.getHashAlgorithm()).isEqualTo("SHA-256");
        assertThat(saved.getSequenceNo()).isEqualTo(1L);
        assertThat(saved.getPreviousEvidenceHash()).isEqualTo(EvidenceSigner.GENESIS_HASH);
        assertThat(saved.getEd25519Signature()).isNotBlank();
        assertThat(saved.getVerificationStatus()).isEqualTo("VERIFIED_ALL_CLAIMS");
        assertThat(CanonicalJsonHasher.sha256Hex(saved.getCanonicalPayloadJson())).isEqualTo(saved.getEvidenceHash());
    }

    @Test
    @DisplayName("Appends hash-chained snapshot when airline notice updates")
    void testProcessTelemetryEvent_AppendsChainOnNewAirlineNotice() {
        EvidenceSnapshotRepository evidenceRepo = mock(EvidenceSnapshotRepository.class);
        EvidenceStreamRegistry streamRegistry = new EvidenceStreamRegistry();
        EvidenceSigner signer = new EvidenceSigner();
        CanonicalJsonHasher hasher = new CanonicalJsonHasher();
        SummaryService ledgerService = new SummaryService(
                openAIClient, repository, evidenceRepo,
                new DisruptionRuleEngine(), hasher, streamRegistry, signer);

        Instant checkedAt = Instant.parse("2026-12-18T10:04:00Z");
        testFlightData.setCheckedAt(checkedAt);

        FlightSummary existing = FlightSummary.builder()
                .id(10L)
                .ident("UAL123")
                .faFlightId(testFlightData.getFaFlightId())
                .summaryText("Initial brief")
                .sourceCheckedAt(checkedAt)
                .generatedAt(checkedAt)
                .build();
        EvidenceSnapshot priorSnap = EvidenceSnapshot.builder()
                .snapshotId("snap-1")
                .ident("UAL123")
                .faFlightId(testFlightData.getFaFlightId())
                .sequenceNo(1L)
                .previousEvidenceHash(EvidenceSigner.GENESIS_HASH)
                .evidenceHash("a".repeat(64))
                .telemetryJson(hasher.toJson(DisruptionTelemetryEvent.builder().flight(testFlightData).build()))
                .build();

        when(repository.findByFaFlightId(testFlightData.getFaFlightId())).thenReturn(Optional.of(existing));
        when(evidenceRepo.findFirstByFaFlightIdOrderBySequenceNoDesc(testFlightData.getFaFlightId()))
                .thenReturn(Optional.of(priorSnap));
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(inv -> inv.getArgument(0));
        when(evidenceRepo.saveAndFlush(any(EvidenceSnapshot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(openAIClient.generateGroundedBrief(any(), any())).thenReturn(GroundedBrief.builder()
                .headline("UAL123 Notice Audit")
                .plainSummary("Airline excuse audit complete.")
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .build());

        ledgerService.processTelemetryEvent(DisruptionTelemetryEvent.builder()
                .flight(testFlightData)
                .airlineNoticeText("Delayed due to severe weather at LAX")
                .build());

        ArgumentCaptor<EvidenceSnapshot> captor = ArgumentCaptor.forClass(EvidenceSnapshot.class);
        verify(evidenceRepo).saveAndFlush(captor.capture());
        EvidenceSnapshot appended = captor.getValue();
        assertThat(appended.getSequenceNo()).isEqualTo(2L);
        assertThat(appended.getPreviousEvidenceHash()).isEqualTo("a".repeat(64));
        assertThat(appended.getEd25519Signature()).isNotBlank();
    }

    @Test
    @DisplayName("Normalizes sub-millisecond timestamps so PostgreSQL TIMESTAMP(6) readback verifies cleanly")
    void testProcessTelemetryEvent_PostgresMicrosecondReadbackStillVerifies() {
        EvidenceSnapshotRepository evidenceRepo = mock(EvidenceSnapshotRepository.class);
        EvidenceStreamRegistry streamRegistry = new EvidenceStreamRegistry();
        EvidenceSigner signer = new EvidenceSigner();
        CanonicalJsonHasher hasher = new CanonicalJsonHasher();
        SummaryService ledgerService = new SummaryService(
                openAIClient, repository, evidenceRepo,
                new DisruptionRuleEngine(), hasher, streamRegistry, signer);

        when(repository.findByFaFlightId(testFlightData.getFaFlightId())).thenReturn(Optional.empty());
        when(evidenceRepo.findFirstByFaFlightIdOrderBySequenceNoDesc(testFlightData.getFaFlightId()))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(FlightSummary.class))).thenAnswer(inv -> {
            FlightSummary s = inv.getArgument(0);
            s.setGeneratedAt(Instant.parse("2026-12-18T10:05:00Z"));
            return s;
        });
        // Simulate PostgreSQL TIMESTAMP(6) truncating sub-microsecond nanos during persistence/readback
        when(evidenceRepo.saveAndFlush(any(EvidenceSnapshot.class))).thenAnswer(inv -> {
            EvidenceSnapshot s = inv.getArgument(0);
            if (s.getSourceCheckedAt() != null) {
                s.setSourceCheckedAt(s.getSourceCheckedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
            }
            return s;
        });
        when(openAIClient.generateGroundedBrief(any(), any())).thenReturn(GroundedBrief.builder()
                .headline("UAL123 Precision Test")
                .plainSummary("UAL123 timestamp precision verified.")
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .build());

        testFlightData.setCheckedAt(Instant.parse("2026-12-18T14:51:01.123456789Z"));
        var receipt = ledgerService.processDirectAudit(DisruptionTelemetryEvent.builder()
                .flight(testFlightData)
                .eventCreatedAt(Instant.parse("2026-12-18T14:51:01.987654321Z"))
                .build());

        var verified = signer.verifyReceipt(receipt, hasher);
        assertThat(verified.isValid()).isTrue();
        assertThat(verified.isSha256Matches()).isTrue();
        assertThat(verified.getEnvelopeVersion()).isEqualTo(EvidenceSigner.ENVELOPE_V3);
        assertThat(verified.getBriefHashMatches()).isTrue();
        assertThat(verified.isSignatureValid()).isTrue();
        assertThat(verified.isTrustedSigner()).isTrue();
    }
}
