package org.noep.sa1.documents;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record DocumentView(Long id, String docType, String docLabel, String documentRef, String issuer,
                           String nameOnDocument, String qualification, Integer passingYear, BigDecimal percentage,
                           LocalDate issueDate, String verificationStatus, boolean nameMatchesProfile, Instant fetchedAt) {

    public static DocumentView of(EducationDocumentReference d) {
        return new DocumentView(d.getId(), d.getDocType().name(), d.getDocType().label(), d.getDocumentRef(), d.getIssuer(),
                d.getNameOnDocument(), d.getQualification(), d.getPassingYear(), d.getPercentage(), d.getIssueDate(),
                d.getVerificationStatus(), d.isNameMatchesProfile(), d.getFetchedAt());
    }
}
