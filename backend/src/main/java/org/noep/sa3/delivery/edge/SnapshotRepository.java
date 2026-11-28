package org.noep.sa3.delivery.edge;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SnapshotRepository extends JpaRepository<Snapshot, Long> {
    Optional<Snapshot> findBySessionId(Long sessionId);

    List<Snapshot> findByCloudSyncedAtIsNullOrderByIdAsc();

    long countByCloudSyncedAtIsNull();
}
