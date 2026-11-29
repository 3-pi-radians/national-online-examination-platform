package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ResultEntryRepository extends JpaRepository<ResultEntry, Long> {
    List<ResultEntry> findByVersionIdOrderByOverallRankAsc(Long versionId);

    List<ResultEntry> findByCandidateId(Long candidateId);

    void deleteByVersionId(Long versionId);
}
