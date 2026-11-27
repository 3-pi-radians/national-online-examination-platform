package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DistributionBundleRepository extends JpaRepository<DistributionBundle, Long> {
    List<DistributionBundle> findByCeremonyIdOrderByIdAsc(Long ceremonyId);

    Optional<DistributionBundle> findByBundleRef(String ref);

    List<DistributionBundle> findByPaperVersionIdOrderByIdAsc(Long versionId);
}
