package org.noep.sa1.documents;

import org.noep.sa1.examconfig.model.DocType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EducationDocumentRepository extends JpaRepository<EducationDocumentReference, Long> {
    List<EducationDocumentReference> findByCandidateIdOrderByDocTypeAsc(Long candidateId);

    Optional<EducationDocumentReference> findByCandidateIdAndDocType(Long candidateId, DocType docType);
}
