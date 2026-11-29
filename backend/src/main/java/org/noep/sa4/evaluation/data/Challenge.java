package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_challenge")
public class Challenge {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String challengeRef;
    private String examCode;
    private Long keyId;
    private String questionKey;
    private Long candidateId;
    private String neid;
    private String explanation;
    private String docName;
    private String docType;
    @Basic(fetch = FetchType.LAZY)
    private byte[] docContent;
    private String docSha256;
    private String feeStatus;
    private String status;
    private String expert;
    private String expertReason;
    private String proposedKeyJson;
    private String decidedBy;
    private String decisionReason;
    private Instant createdAt;
    private Instant decidedAt;
}
