package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff_document (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff_document")
public class StaffDocument {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long staffId;
    private String docType;
    private String fileName;
    private String contentType;
    private int sizeBytes;
    private String sha256;
    @Basic(fetch = FetchType.LAZY)
    private byte[] content;
    private String verificationStatus;
    private String verificationRef;
    private Instant uploadedAt;
}
