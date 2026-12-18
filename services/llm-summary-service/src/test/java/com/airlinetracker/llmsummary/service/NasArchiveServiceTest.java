package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.llmsummary.entity.NasArchiveHeartbeat;
import com.airlinetracker.llmsummary.entity.NasArchiveSnapshot;
import com.airlinetracker.llmsummary.repository.NasArchiveHeartbeatRepository;
import com.airlinetracker.llmsummary.repository.NasArchiveSnapshotRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class NasArchiveServiceTest {

    @Test
    void deduplicatesByRawHashAndQueriesHistoricalWindow() {
        NasArchiveSnapshotRepository repo = mock(NasArchiveSnapshotRepository.class);
        NasArchiveHeartbeatRepository heartbeatRepo = mock(NasArchiveHeartbeatRepository.class);
        NasArchiveService service = new NasArchiveService(repo, heartbeatRepo);
        Instant t1 = Instant.parse("2026-12-18T08:00:00Z");

        NasDelayProgram ordStop = NasDelayProgram.builder()
                .airportCode("ORD")
                .programType("GROUND_STOP")
                .reason("thunderstorms")
                .commercialImpact(true)
                .classification("COMMERCIAL_GROUND_STOP")
                .build();

        when(repo.existsByRawXmlSha256("hash-1")).thenReturn(false).thenReturn(true);
        assertThat(service.archiveSnapshot("hash-1", t1, List.of(ordStop))).isEqualTo(1);
        assertThat(service.archiveSnapshot("hash-1", t1, List.of(ordStop))).isEqualTo(0);
        // Empty 0-program snapshot MUST still record a heartbeat to prove clear-airspace polling
        assertThat(service.archiveSnapshot("hash-clear", t1.plusSeconds(300), List.of())).isEqualTo(0);
        verify(heartbeatRepo, times(3)).save(any(NasArchiveHeartbeat.class));
        verify(repo, times(1)).saveAll(anyList());

        when(heartbeatRepo.countByCapturedAtBetween(t1.minusSeconds(60), t1.plusSeconds(600))).thenReturn(2L);
        assertThat(service.countHeartbeats(t1.minusSeconds(60), t1.plusSeconds(600))).isEqualTo(2L);

        when(repo.findByAirportCodeInAndCapturedAtBetweenOrderByCapturedAtDesc(
                eq(List.of("ORD", "JFK")), any(), any()))
                .thenReturn(List.of(NasArchiveSnapshot.builder()
                        .airportCode("ORD")
                        .programType("GROUND_STOP")
                        .classification("COMMERCIAL_GROUND_STOP")
                        .commercialImpact(true)
                        .reason("thunderstorms")
                        .capturedAt(t1)
                        .rawXmlSha256("hash-1")
                        .build()));

        List<NasDelayProgram> historical = service.queryWindow(
                List.of("ORD", "JFK"), t1.minusSeconds(3600), t1.plusSeconds(3600));
        assertThat(historical).hasSize(1);
        assertThat(historical.get(0).getSource()).contains("FAA NAS Archive");
        assertThat(historical.get(0).getCommercialImpact()).isTrue();
    }
}
