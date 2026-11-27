package org.noep.sa1.consent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ConsentRepository extends JpaRepository<ConsentRecord, Long> {
    List<ConsentRecord> findByCandidateIdOrderByRecordedAtDesc(Long candidateId);

    @Modifying
    @Query("update ConsentRecord c set c.candidateId = :candidateId where c.registrationSessionId = :sessionId")
    int linkToCandidate(String sessionId, Long candidateId);
}
