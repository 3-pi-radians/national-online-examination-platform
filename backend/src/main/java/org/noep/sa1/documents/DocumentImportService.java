package org.noep.sa1.documents;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa4.gateway.api.DigiLockerGateway.IssuedDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Stores references/metadata of DigiLocker documents for a candidate (upsert per document type). */
@Service
@RequiredArgsConstructor
public class DocumentImportService {

    private final EducationDocumentRepository repository;

    @Transactional
    public List<EducationDocumentReference> importDocuments(CandidateProfile candidate, List<IssuedDocument> issued, String provider) {
        Instant now = Instant.now();
        for (IssuedDocument d : issued) {
            if (!DocType.isKnown(d.docType())) {
                continue;
            }
            DocType type = DocType.valueOf(d.docType());
            EducationDocumentReference ref = repository.findByCandidateIdAndDocType(candidate.getId(), type)
                    .orElseGet(EducationDocumentReference::new);
            ref.setCandidateId(candidate.getId());
            ref.setDocType(type);
            ref.setDocumentRef(d.documentRef());
            ref.setIssuer(d.issuer());
            ref.setNameOnDocument(d.nameOnDocument());
            ref.setQualification(d.qualification());
            ref.setPassingYear(d.passingYear());
            ref.setPercentage(d.percentage());
            ref.setIssueDate(d.issueDate());
            ref.setVerificationStatus(d.verified() ? "VERIFIED" : "UNVERIFIABLE");
            ref.setNameMatchesProfile(normalise(d.nameOnDocument()).equals(normalise(candidate.getFullName())));
            ref.setProvider(provider);
            ref.setFetchedAt(now);
            repository.save(ref);
        }
        return repository.findByCandidateIdOrderByDocTypeAsc(candidate.getId());
    }

    private static String normalise(String name) {
        return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
