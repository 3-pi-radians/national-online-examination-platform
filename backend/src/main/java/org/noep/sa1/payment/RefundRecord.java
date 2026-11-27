package org.noep.sa1.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "refund_record")
public class RefundRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String refundRef;
    private String providerRefundId;
    private Long paymentOrderId;
    private long amountPaise;
    private String reason;
    private String status;
    private String requestedBy;
    private Instant createdAt;
    private Instant processedAt;
}
