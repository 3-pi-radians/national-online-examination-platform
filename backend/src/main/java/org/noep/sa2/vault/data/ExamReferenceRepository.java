package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExamReferenceRepository extends JpaRepository<ExamReference, Long> {
    Optional<ExamReference> findByExamCode(String code);

    List<ExamReference> findAllByOrderByExamCodeAsc();
}
