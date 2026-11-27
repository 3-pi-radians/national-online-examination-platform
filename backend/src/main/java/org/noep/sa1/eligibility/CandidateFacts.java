package org.noep.sa1.eligibility;

import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * Everything the engine is allowed to know about a candidate: verified profile, declared highest
 * qualification, DigiLocker document metadata and the number of earlier attempts per exam series.
 */
public record CandidateFacts(LocalDate dateOfBirth, String gender, Category category, boolean pwd,
                             QualificationLevel declaredQualification, Map<DocType, DocFact> documents,
                             Map<String, Integer> attemptsBySeries) {

    public record DocFact(boolean verified, boolean nameMatches, Integer passingYear, BigDecimal percentage) {
        public boolean usable() {
            return verified && nameMatches;
        }
    }
}
