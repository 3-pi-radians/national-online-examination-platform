package org.noep.sa1.examconfig;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ExamBodyRepository extends JpaRepository<ExamBody, Long> {
    Optional<ExamBody> findByCode(String code);
}
