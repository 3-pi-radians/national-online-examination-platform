package org.noep.sa1.payment;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {
    Optional<PaymentOrder> findByOrderRef(String orderRef);

    Optional<PaymentOrder> findByIdempotencyKey(String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PaymentOrder o where o.providerOrderId = :providerOrderId")
    Optional<PaymentOrder> lockByProviderOrderId(String providerOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PaymentOrder o where o.orderRef = :orderRef")
    Optional<PaymentOrder> lockByOrderRef(String orderRef);

    List<PaymentOrder> findByApplicationIdOrderByCreatedAtDesc(Long applicationId);

    List<PaymentOrder> findByApplicationIdInOrderByCreatedAtDesc(Collection<Long> applicationIds);

    List<PaymentOrder> findAllByOrderByCreatedAtDesc();

    List<PaymentOrder> findByStatusIn(Collection<PaymentOrder.Status> statuses);

    long countByApplicationId(Long applicationId);
}
