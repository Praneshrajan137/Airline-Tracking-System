package com.airlinetracker.llmsummary.repository;

import com.airlinetracker.llmsummary.entity.NasArchiveSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface NasArchiveSnapshotRepository extends JpaRepository<NasArchiveSnapshot, Long> {
    boolean existsByRawXmlSha256(String rawXmlSha256);

    List<NasArchiveSnapshot> findByAirportCodeInAndCapturedAtBetweenOrderByCapturedAtDesc(
            List<String> airportCodes, Instant start, Instant end);
}
