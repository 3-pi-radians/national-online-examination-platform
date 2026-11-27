package org.noep.sa1.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "payment_order")
public class PaymentOrder {
    public enum Status { CREATED, PENDING, PAID, FAILED, CANCELLED, EXPIRED, REFUNDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String orderRef;
    private String provider;
    private String providerOrderId;
    private String checkoutUrl;
    private Long applicationId;
    private Long feeAssessmentId;
    private long amountPaise;
    private String currency;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String idempotencyKey;
    private int attemptNo;
    private String failureReason;
    private String receiptNumber;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant paidAt;
    @Version
    private long version;
}
