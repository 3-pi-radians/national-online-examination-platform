package org.noep.sa1.auth;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.config.NoepProperties;
import org.noep.common.error.ApiException;
import org.noep.common.ratelimit.RateLimiter;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.PrincipalType;
import org.noep.common.security.SessionTokenService;
import org.noep.common.security.SessionTokenService.IssuedToken;
import org.noep.common.web.RequestContext;
import org.noep.sa1.admin.AdminPrincipalResolver;
import org.noep.sa1.admin.AdminUser;
import org.noep.sa1.admin.AdminUserRepository;
import org.noep.sa1.candidate.CandidateAuth;
import org.noep.sa1.candidate.CandidateAuthRepository;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Password login for candidates (NEID or e-mail) and administrators. Aadhaar eKYC is NOT repeated at
 * login: identity was verified once at registration. Includes per-IP rate limiting, account lockout
 * after repeated failures, constant-time behaviour for unknown accounts and audit of every attempt.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final CandidateRepository candidates;
    private final CandidateAuthRepository candidateAuth;
    private final AdminUserRepository admins;
    private final AdminPrincipalResolver adminResolver;
    private final PasswordEncoder encoder;
    private final SessionTokenService sessions;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final NoepProperties props;

    /** Real BCrypt hash compared against for unknown accounts, so response time does not reveal them. */
    private String dummyHash;

    @jakarta.annotation.PostConstruct
    void initDummyHash() {
        dummyHash = encoder.encode("timing-equaliser-" + System.nanoTime());
    }

    public record LoginResult(String token, Instant expiresAt, int idleTimeoutMinutes, String role, String name,
                              String neid, List<String> permissions) {}

    public LoginResult loginCandidate(String loginId, String password) {
        limitByIp();
        String id = loginId.trim();
        Optional<CandidateProfile> found = id.contains("@")
                ? candidates.findByEmail(id.toLowerCase(Locale.ROOT))
                : candidates.findByNeid(id.toUpperCase(Locale.ROOT));
        if (found.isEmpty() || !"ACTIVE".equals(found.get().getStatus())) {
            encoder.matches(password, dummyHash);
            audit.recordAs("ANONYMOUS", null, "LOGIN_FAILED", "CANDIDATE", null, "reason=unknown_account");
            throw invalid();
        }
        CandidateProfile c = found.get();
        CandidateAuth auth = candidateAuth.findById(c.getId()).orElseThrow(this::invalid);
        Instant now = Instant.now();
        if (auth.getLockedUntil() != null && now.isBefore(auth.getLockedUntil())) {
            audit.recordAs("CANDIDATE", c.getNeid(), "LOGIN_BLOCKED_LOCKED", "CANDIDATE", c.getId(), null);
            throw locked();
        }
        if (!encoder.matches(password, auth.getPasswordHash())) {
            registerFailure(auth, c.getNeid(), c.getId());
            throw invalid();
        }
        auth.setFailedAttempts(0);
        auth.setLockedUntil(null);
        auth.setLastLoginAt(now);
        candidateAuth.save(auth);
        IssuedToken t = sessions.issue(PrincipalType.CANDIDATE, c.getId());
        audit.recordAs("CANDIDATE", c.getNeid(), "LOGIN_SUCCESS", "CANDIDATE", c.getId(), null);
        return new LoginResult(t.token(), t.expiresAt(), t.idleTimeoutMinutes(), "CANDIDATE", c.getFullName(),
                c.getNeid(), List.of());
    }

    public LoginResult loginAdmin(String username, String password) {
        limitByIp();
        Optional<AdminUser> found = admins.findByUsername(username.trim().toLowerCase(Locale.ROOT));
        if (found.isEmpty() || !found.get().isActive()) {
            encoder.matches(password, dummyHash);
            audit.recordAs("ANONYMOUS", null, "ADMIN_LOGIN_FAILED", "ADMIN", null, "reason=unknown_account");
            throw invalid();
        }
        AdminUser a = found.get();
        Instant now = Instant.now();
        if (a.getLockedUntil() != null && now.isBefore(a.getLockedUntil())) {
            throw locked();
        }
        if (!encoder.matches(password, a.getPasswordHash())) {
            a.setFailedAttempts(a.getFailedAttempts() + 1);
            if (a.getFailedAttempts() >= props.security().loginMaxFailures()) {
                a.setLockedUntil(now.plus(Duration.ofMinutes(props.security().loginLockMinutes())));
                a.setFailedAttempts(0);
            }
            admins.save(a);
            audit.recordAs("ADMIN", a.getUsername(), "ADMIN_LOGIN_FAILED", "ADMIN", a.getId(), "reason=bad_password");
            throw invalid();
        }
        a.setFailedAttempts(0);
        a.setLockedUntil(null);
        admins.save(a);
        IssuedToken t = sessions.issue(PrincipalType.ADMIN, a.getId());
        AuthPrincipal p = adminResolver.resolve(a.getId()).orElseThrow(this::invalid);
        audit.recordAs("ADMIN", a.getUsername(), "ADMIN_LOGIN_SUCCESS", "ADMIN", a.getId(), null);
        return new LoginResult(t.token(), t.expiresAt(), t.idleTimeoutMinutes(), "ADMIN", a.getFullName(), null,
                p.authorities().stream().filter(s -> s.startsWith("PERM_")).map(s -> s.substring(5)).sorted().toList());
    }

    public void logout(String token, AuthPrincipal principal) {
        sessions.revoke(token);
        audit.recordAs(principal.type().name(), principal.displayName(), "LOGOUT", principal.type().name(), principal.id(), null);
    }

    private void registerFailure(CandidateAuth auth, String neid, Long id) {
        auth.setFailedAttempts(auth.getFailedAttempts() + 1);
        String details = "reason=bad_password attempts=" + auth.getFailedAttempts();
        if (auth.getFailedAttempts() >= props.security().loginMaxFailures()) {
            auth.setLockedUntil(Instant.now().plus(Duration.ofMinutes(props.security().loginLockMinutes())));
            auth.setFailedAttempts(0);
            details = "reason=bad_password account_locked";
        }
        candidateAuth.save(auth);
        audit.recordAs("CANDIDATE", neid, "LOGIN_FAILED", "CANDIDATE", id, details);
    }

    private void limitByIp() {
        rateLimiter.check("login:ip:" + RequestContext.clientIp(), props.rateLimit().loginPerIp(),
                Duration.ofMinutes(props.rateLimit().loginWindowMinutes()));
    }

    private ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Incorrect login ID or password");
    }

    private ApiException locked() {
        return new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                "Too many failed attempts. Your account is temporarily locked; try again later.");
    }
}
