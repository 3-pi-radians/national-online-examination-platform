package org.noep.sa1.allocation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CentreAllocationRepository extends JpaRepository<CentreAllocation, Long> {
    List<CentreAllocation> findByExamIdAndStatus(Long examId, String status);

    Optional<CentreAllocation> findByActiveKey(String key);

    List<CentreAllocation> findByApplicationIdOrderByIdDesc(Long applicationId);

    List<CentreAllocation> findByCentreIdAndStatus(Long centreId, String status);

    List<CentreAllocation> findByLabIdAndShiftIdAndStatus(Long labId, Long shiftId, String status);

    List<CentreAllocation> findByCentreIdOrderByIdDesc(Long centreId);
}
