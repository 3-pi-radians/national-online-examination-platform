package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ChallengeRepository extends JpaRepository<Challenge, Long> {
    Optional<Challenge> findByChallengeRef(String ref);

    List<Challenge> findByCandidateIdOrderByCreatedAtDesc(Long candidateId);

    List<Challenge> findByExamCodeOrderByCreatedAtDesc(String exam);

    List<Challenge> findAllByOrderByCreatedAtDesc();

    List<Challenge> findByKeyIdAndStatus(Long keyId, String status);

    long countByStatusIn(Collection<String> statuses);
}
