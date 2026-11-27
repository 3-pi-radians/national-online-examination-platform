package org.noep.sa1.documents;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.noep.sa1.examconfig.model.DocType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Reference + minimal metadata of a DigiLocker-issued document. The document itself (PDF/XML) is NOT
 * stored – only what eligibility needs (data minimisation).
 */
@Getter
@Setter
@Entity
@Table(name = "education_document_reference")
public class EducationDocumentReference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long candidateId;
    @Enumerated(EnumType.STRING)
    private DocType docType;
    private String documentRef;
    private String issuer;
    private String nameOnDocument;
    private String qualification;
    private Integer passingYear;
    private BigDecimal percentage;
    private LocalDate issueDate;
    private String verificationStatus;
    private boolean nameMatchesProfile;
    private String provider;
    private Instant fetchedAt;

    public boolean isUsable() {
        return "VERIFIED".equals(verificationStatus) && nameMatchesProfile;
    }
}
