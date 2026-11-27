package org.noep.common.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;

public interface AuthSessionRepository extends JpaRepository<AuthSession, Long> {
    Optional<AuthSession> findByTokenHash(String tokenHash);

    @Modifying
    @Query("update AuthSession s set s.revokedAt = :now where s.principalType = :type and s.principalId = :id and s.revokedAt is null")
    int revokeAll(PrincipalType type, Long id, Instant now);
}
