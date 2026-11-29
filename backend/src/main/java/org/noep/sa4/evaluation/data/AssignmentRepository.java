package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssignmentRepository extends JpaRepository<Assignment, Long> {
    Optional<Assignment> findByActiveKey(String key);

    List<Assignment> findByEvaluatorOrderByAssignedAtDesc(String evaluator);

    List<Assignment> findByStatusOrderBySubmittedAtAsc(String status);

    List<Assignment> findBySheetIdOrderByIdDesc(Long sheetId);

    List<Assignment> findAllByOrderByIdDesc();
}
