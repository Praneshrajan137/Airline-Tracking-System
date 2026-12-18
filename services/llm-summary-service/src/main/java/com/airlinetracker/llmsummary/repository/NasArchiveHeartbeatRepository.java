package com.airlinetracker.llmsummary.repository;

import com.airlinetracker.llmsummary.entity.NasArchiveHeartbeat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface NasArchiveHeartbeatRepository extends JpaRepository<NasArchiveHeartbeat, Long> {
    long countByCapturedAtBetween(Instant start, Instant end);
}
