package org.noep.sa1.allocation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AdmitCardRepository extends JpaRepository<AdmitCard, Long> {
    Optional<AdmitCard> findByActiveKey(String key);

    Optional<AdmitCard> findByTokenId(String tokenId);

    Optional<AdmitCard> findByCardNo(String cardNo);

    List<AdmitCard> findByApplicationIdOrderByIdDesc(Long applicationId);
}
