package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaperVersionRepository extends JpaRepository<PaperVersion, Long> {
    List<PaperVersion> findByPaperIdOrderByVersionNoAsc(Long paperId);

    List<PaperVersion> findByStatusInOrderByIdDesc(Collection<PaperStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from PaperVersion v where v.id = :id")
    Optional<PaperVersion> lockById(@Param("id") Long id);
}
