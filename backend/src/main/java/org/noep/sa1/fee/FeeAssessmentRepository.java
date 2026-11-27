package org.noep.sa1.fee;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface FeeAssessmentRepository extends JpaRepository<FeeAssessment, Long> {
    Optional<FeeAssessment> findByApplicationIdAndIsCurrentTrue(Long applicationId);

    @Modifying
    @Query("update FeeAssessment f set f.isCurrent = false where f.applicationId = :applicationId and f.isCurrent = true")
    int retireCurrent(Long applicationId);
}
