package org.noep.sa1.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {
    boolean existsByEntryTypeAndReference(String entryType, String reference);

    List<LedgerEntry> findByPaymentOrderId(Long paymentOrderId);

    @Query("select coalesce(sum(case when l.entryType = 'CHARGE' then l.amountPaise else -l.amountPaise end), 0) from LedgerEntry l where l.paymentOrderId = :orderId")
    long netForOrder(Long orderId);
}
