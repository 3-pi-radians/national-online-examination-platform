package org.noep.sa1.application;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExamApplicationRepository extends JpaRepository<ExamApplication, Long> {
    List<ExamApplication> findByCandidateIdOrderByCreatedAtDesc(Long candidateId);

    Optional<ExamApplication> findByIdAndCandidateId(Long id, Long candidateId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ExamApplication a where a.id = :id")
    Optional<ExamApplication> lockById(Long id);

    List<ExamApplication> findAllByOrderByUpdatedAtDesc();

    List<ExamApplication> findByStatusOrderByUpdatedAtDesc(ApplicationStatus status);

    long countByCandidateIdAndExamIdInAndStatusAndIdNot(Long candidateId, Collection<Long> examIds,
                                                        ApplicationStatus status, Long excludeId);

    Optional<ExamApplication> findByDedupeKey(String dedupeKey);

    List<ExamApplication> findByExamIdOrderByIdAsc(Long examId);
}
