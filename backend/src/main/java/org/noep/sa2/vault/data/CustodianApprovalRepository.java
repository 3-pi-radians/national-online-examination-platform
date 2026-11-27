package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CustodianApprovalRepository extends JpaRepository<CustodianApproval, Long> {
    List<CustodianApproval> findByCeremonyIdOrderByIdAsc(Long ceremonyId);

    Optional<CustodianApproval> findByCeremonyIdAndCustodianId(Long ceremonyId, Long custodianId);
}
