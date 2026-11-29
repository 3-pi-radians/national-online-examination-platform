package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_grievance")
public class Grievance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String grievanceRef;
    private Long candidateId;
    private String neid;
    private String examCode;
    private String category;
    private String description;
    private String docName;
    private String docType;
    @Basic(fetch = FetchType.LAZY)
    private byte[] docContent;
    private String docSha256;
    private String status;
    private String assignedTo;
    private String resolution;
    private String outcome;
    private Instant createdAt;
    private Instant updatedAt;
}
