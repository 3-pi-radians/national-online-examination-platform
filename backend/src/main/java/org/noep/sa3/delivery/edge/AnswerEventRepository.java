package org.noep.sa3.delivery.edge;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AnswerEventRepository extends JpaRepository<AnswerEvent, Long> {
    Optional<AnswerEvent> findByEventId(String id);

    List<AnswerEvent> findTop500ByCloudSyncedAtIsNullOrderByIdAsc();

    long countByCloudSyncedAtIsNull();

    long countBySessionIdAndCloudSyncedAtIsNull(Long sessionId);

    long countBySessionId(Long sessionId);

    @Query("select min(e.seq) from AnswerEvent e where e.sessionId = :sid and e.cloudSyncedAt is null")
    Long minUnsyncedSeq(@Param("sid") Long sid);
}
