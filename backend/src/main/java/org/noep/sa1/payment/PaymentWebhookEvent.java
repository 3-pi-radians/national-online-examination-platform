package org.noep.sa1.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "payment_webhook_event")
public class PaymentWebhookEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String providerEventId;
    private String eventType;
    private boolean signatureValid;
    private String payload;
    private String result;
    private Instant receivedAt;
}
