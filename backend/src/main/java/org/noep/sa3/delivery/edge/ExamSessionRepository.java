package org.noep.sa3.delivery.edge;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExamSessionRepository extends JpaRepository<ExamSession, Long> {
    Optional<ExamSession> findBySessionRef(String ref);

    Optional<ExamSession> findByCheckinId(Long id);

    List<ExamSession> findByCandidateIdOrderByIdDesc(Long candidateId);

    List<ExamSession> findByStatusIn(Collection<String> statuses);

    List<ExamSession> findByCentreCode(String centre);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ExamSession s where s.id = :id")
    Optional<ExamSession> lockById(@Param("id") Long id);
}
