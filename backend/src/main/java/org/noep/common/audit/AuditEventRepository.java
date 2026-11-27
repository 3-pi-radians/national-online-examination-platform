package org.noep.common.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {
    Optional<AuditEvent> findTopByOrderByIdDesc();

    List<AuditEvent> findAllByOrderByIdAsc();

    Page<AuditEvent> findAllByOrderByIdDesc(Pageable pageable);

    Page<AuditEvent> findByEntityTypeAndEntityIdOrderByIdDesc(String entityType, String entityId, Pageable pageable);

    boolean existsByActionAndEntityId(String action, String entityId);
}
