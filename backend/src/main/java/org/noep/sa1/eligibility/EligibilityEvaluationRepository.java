package org.noep.sa1.eligibility;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface EligibilityEvaluationRepository extends JpaRepository<EligibilityEvaluation, Long> {
    Optional<EligibilityEvaluation> findByApplicationIdAndIsCurrentTrue(Long applicationId);

    List<EligibilityEvaluation> findByApplicationIdOrderByEvaluatedAtDesc(Long applicationId);

    List<EligibilityEvaluation> findByReviewStatusAndIsCurrentTrueOrderByEvaluatedAtAsc(String reviewStatus);

    @Modifying
    @Query("update EligibilityEvaluation e set e.isCurrent = false where e.applicationId = :applicationId and e.isCurrent = true")
    int retireCurrent(Long applicationId);
}
