package org.noep.sa1.notification;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByCandidateIdOrderByCreatedAtDesc(Long candidateId);

    List<Notification> findTop50ByStatusInAndNextRetryAtBeforeOrderByNextRetryAtAsc(Collection<String> statuses, Instant before);

    Page<Notification> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
