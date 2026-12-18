package com.airlinetracker.llmsummary.repository;

import com.airlinetracker.llmsummary.entity.EvidenceSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface EvidenceSnapshotRepository extends JpaRepository<EvidenceSnapshot, Long> {
    Optional<EvidenceSnapshot> findByFaFlightId(String faFlightId);
}
