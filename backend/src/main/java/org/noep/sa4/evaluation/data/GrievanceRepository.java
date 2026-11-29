package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GrievanceRepository extends JpaRepository<Grievance, Long> {
    Optional<Grievance> findByGrievanceRef(String ref);

    List<Grievance> findByCandidateIdOrderByCreatedAtDesc(Long candidateId);

    List<Grievance> findAllByOrderByUpdatedAtDesc();

    long countByStatusIn(Collection<String> statuses);
}
