package org.noep.sa1.allocation;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "allocation_pending")
public class PendingAllocation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long applicationId;
    private Long examId;
    private String reasonCode;
    private String reason;
    private Long runId;
    private String status;
    private String openKey;
    private Instant createdAt;
    private Instant resolvedAt;
}
