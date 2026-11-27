package org.noep.sa1.notification;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "notification")
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long candidateId;
    private String channel;
    private String templateCode;
    private String recipient;
    private String subject;
    private String body;
    private String status;
    private int attempts;
    private String lastError;
    private String providerMessageId;
    private Instant createdAt;
    private Instant sentAt;
    private Instant nextRetryAt;
}
