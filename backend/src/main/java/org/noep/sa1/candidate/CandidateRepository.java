package org.noep.sa1.candidate;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CandidateRepository extends JpaRepository<CandidateProfile, Long> {
    Optional<CandidateProfile> findByNeid(String neid);

    Optional<CandidateProfile> findByEmail(String email);

    boolean existsByNeid(String neid);

    boolean existsByIdentityHash(String identityHash);

    boolean existsByEmail(String email);

    boolean existsByMobile(String mobile);
}
