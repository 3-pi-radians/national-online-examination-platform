package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface KeyCeremonyRepository extends JpaRepository<KeyCeremony, Long> {
    List<KeyCeremony> findByPaperVersionIdOrderByIdDesc(Long versionId);

    List<KeyCeremony> findAllByOrderByIdDesc();

    Optional<KeyCeremony> findByCeremonyRef(String ref);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from KeyCeremony c where c.id = :id")
    Optional<KeyCeremony> lockById(@Param("id") Long id);
}
