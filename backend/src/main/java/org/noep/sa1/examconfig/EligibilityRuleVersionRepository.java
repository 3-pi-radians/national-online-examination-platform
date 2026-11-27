package org.noep.sa1.examconfig;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EligibilityRuleVersionRepository extends JpaRepository<EligibilityRuleVersion, Long> {
    Optional<EligibilityRuleVersion> findByExamIdAndActiveTrue(Long examId);

    List<EligibilityRuleVersion> findByExamIdOrderByVersionNoDesc(Long examId);

    Optional<EligibilityRuleVersion> findTopByExamIdOrderByVersionNoDesc(Long examId);
}
