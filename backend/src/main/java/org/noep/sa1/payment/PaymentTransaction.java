package org.noep.sa1.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "payment_transaction")
public class PaymentTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long paymentOrderId;
    private String providerPaymentId;
    private String method;
    private String status;
    private long amountPaise;
    private String failureReason;
    private String source;
    private Instant eventAt;
    private Instant createdAt;
    private Instant updatedAt;
}
