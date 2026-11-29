package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AnswerSheetRepository extends JpaRepository<AnswerSheet, Long> {
    Optional<AnswerSheet> findBySessionRef(String ref);

    Optional<AnswerSheet> findBySheetRef(String ref);

    List<AnswerSheet> findByExamCodeOrderByIdAsc(String examCode);

    List<AnswerSheet> findByCandidateIdOrderByIdDesc(Long candidateId);

    List<AnswerSheet> findByStatus(String status);

    List<AnswerSheet> findByExamCodeAndPaperRefAndPaperVersionAndSetLabel(String exam, String paperRef, Integer paperVersion, String set);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AnswerSheet s where s.id = :id")
    Optional<AnswerSheet> lockById(@Param("id") Long id);
}
