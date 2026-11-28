package org.noep.sa1.allocation;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "allocation_run")
public class AllocationRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String runRef;
    private Long examId;
    private String status;
    private boolean useFallback;
    private String resultHash;
    private String summaryJson;
    private String createdBy;
    private Instant createdAt;
    private String confirmedBy;
    private Instant confirmedAt;
    @Version
    private long version;
}
