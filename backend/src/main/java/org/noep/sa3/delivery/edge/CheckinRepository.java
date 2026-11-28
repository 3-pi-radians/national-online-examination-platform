package org.noep.sa3.delivery.edge;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CheckinRepository extends JpaRepository<Checkin, Long> {
    Optional<Checkin> findByAllocationRef(String ref);

    List<Checkin> findByCentreCodeOrderByCheckedInAtDesc(String centre);

    List<Checkin> findByCandidateId(Long candidateId);
}
