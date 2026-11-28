package org.noep.sa1.allocation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AllocationRunRepository extends JpaRepository<AllocationRun, Long> {
    List<AllocationRun> findByExamIdOrderByIdDesc(Long examId);

    Optional<AllocationRun> findByRunRef(String ref);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AllocationRun r where r.id = :id")
    Optional<AllocationRun> lockById(@Param("id") Long id);
}
