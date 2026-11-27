package org.noep.sa1.payment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RefundRecordRepository extends JpaRepository<RefundRecord, Long> {
    Optional<RefundRecord> findByPaymentOrderId(Long paymentOrderId);
}
