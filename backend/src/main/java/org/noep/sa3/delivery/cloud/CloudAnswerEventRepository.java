package org.noep.sa3.delivery.cloud;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CloudAnswerEventRepository extends JpaRepository<CloudAnswerEvent, Long> {
    boolean existsByEventId(String id);

    long countBySessionRef(String ref);
}
