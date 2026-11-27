package org.noep.common.security;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.common.web.RequestContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Opaque bearer-token sessions. Only the SHA-256 of the token is stored, so a database leak does not
 * reveal usable tokens. Sessions have an idle timeout and an absolute lifetime and can be revoked (logout).
 */
@Slf4j
@Service
public class SessionTokenService {

    private final AuthSessionRepository repository;
    private final NoepProperties props;
    private final Map<PrincipalType, PrincipalResolver> resolvers = new EnumMap<>(PrincipalType.class);

    public SessionTokenService(AuthSessionRepository repository, NoepProperties props, List<PrincipalResolver> resolvers) {
        this.repository = repository;
        this.props = props;
        resolvers.forEach(r -> this.resolvers.put(r.supports(), r));
    }

    public record IssuedToken(String token, Instant expiresAt, int idleTimeoutMinutes) {}

    public enum Validation { VALID, MISSING, INVALID, EXPIRED }

    public record ValidationResult(Validation status, AuthPrincipal principal) {}

    @Transactional
    public IssuedToken issue(PrincipalType type, Long principalId) {
        String token = Refs.token();
        Instant now = Instant.now();
        AuthSession s = new AuthSession();
        s.setTokenHash(Hashing.sha256Hex(token));
        s.setPrincipalType(type);
        s.setPrincipalId(principalId);
        s.setCreatedAt(now);
        s.setLastSeenAt(now);
        s.setExpiresAt(now.plus(Duration.ofHours(props.security().sessionAbsoluteHours())));
        s.setClientIp(RequestContext.clientIp());
        repository.save(s);
        return new IssuedToken(token, s.getExpiresAt(), props.security().sessionIdleMinutes());
    }

    @Transactional
    public ValidationResult validate(String token) {
        if (token == null || token.isBlank()) {
            return new ValidationResult(Validation.MISSING, null);
        }
        Optional<AuthSession> found = repository.findByTokenHash(Hashing.sha256Hex(token));
        if (found.isEmpty() || found.get().getRevokedAt() != null) {
            return new ValidationResult(Validation.INVALID, null);
        }
        AuthSession s = found.get();
        Instant now = Instant.now();
        Duration idle = Duration.ofMinutes(props.security().sessionIdleMinutes());
        if (now.isAfter(s.getExpiresAt()) || now.isAfter(s.getLastSeenAt().plus(idle))) {
            s.setRevokedAt(now);
            return new ValidationResult(Validation.EXPIRED, null);
        }
        PrincipalResolver resolver = resolvers.get(s.getPrincipalType());
        Optional<AuthPrincipal> principal = resolver == null ? Optional.empty() : resolver.resolve(s.getPrincipalId());
        if (principal.isEmpty()) {
            s.setRevokedAt(now);
            return new ValidationResult(Validation.INVALID, null);
        }
        if (Duration.between(s.getLastSeenAt(), now).getSeconds() > 30) {
            s.setLastSeenAt(now);
        }
        return new ValidationResult(Validation.VALID, principal.get());
    }

    @Transactional
    public void revoke(String token) {
        if (token == null) {
            return;
        }
        repository.findByTokenHash(Hashing.sha256Hex(token)).ifPresent(s -> {
            if (s.getRevokedAt() == null) {
                s.setRevokedAt(Instant.now());
            }
        });
    }
}
