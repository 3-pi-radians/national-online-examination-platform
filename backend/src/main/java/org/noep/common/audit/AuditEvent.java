package org.noep.common.audit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "audit_event")
public class AuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Instant occurredAt;
    private String actorType;
    private String actorId;
    private String action;
    private String entityType;
    private String entityId;
    private String details;
    private String clientIp;
    private String requestId;
    private String prevHash;
    private String hash;
}
