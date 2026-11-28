package org.noep.sa3.delivery.cloud;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CloudSubmissionRepository extends JpaRepository<CloudSubmission, Long> {
    Optional<CloudSubmission> findBySessionRef(String ref);

    List<CloudSubmission> findBySa4StatusNot(String status);

    List<CloudSubmission> findAllByOrderByReceivedAtDesc();
}
