package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_result_version")
public class ResultVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String examCode;
    private int versionNo;
    private String status;
    private String method;
    private String tieBreak;
    private String rulesJson;
    private String summaryJson;
    private String dataHash;
    private String note;
    private String generatedBy;
    private Instant generatedAt;
    private String approvedBy;
    private Instant approvedAt;
    private String publishedBy;
    private Instant publishedAt;
}
