package org.noep.sa1.registration;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface IdentityVerificationRepository extends JpaRepository<IdentityVerification, Long> {
    List<IdentityVerification> findByCandidateIdOrderByVerifiedAtDesc(Long candidateId);

    @Modifying
    @Query("update IdentityVerification v set v.candidateId = :candidateId where v.registrationSessionId = :sessionId")
    int linkToCandidate(String sessionId, Long candidateId);
}
