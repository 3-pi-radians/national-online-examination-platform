package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper_version (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper_version")
public class PaperVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long paperId;
    private int versionNo;
    @Enumerated(EnumType.STRING)
    private PaperMode mode;
    private Long blueprintVersionId;
    private int durationMinutes;
    private BigDecimal totalMarks;
    private String instructions;
    @Enumerated(EnumType.STRING)
    private PaperStatus status;
    private Long createdBy;
    private Instant createdAt;
    private Long reviewerId;
    private Long approvedBy;
    private Instant approvedAt;
    private Instant frozenAt;
    private String contentHash;
    private Instant encryptedAt;
    private Instant releasedAt;
    @Version
    private long version;
}
