package org.noep.sa1.registration;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.common.config.NoepProperties;
import org.noep.common.error.ApiException;
import org.noep.common.ratelimit.RateLimiter;
import org.noep.common.util.Hashing;
import org.noep.common.util.Masking;
import org.noep.common.util.Refs;
import org.noep.common.web.RequestContext;
import org.noep.sa1.candidate.*;
import org.noep.sa1.consent.ConsentRepository;
import org.noep.sa1.consent.ConsentService;
import org.noep.sa1.notification.NotificationService;
import org.noep.sa1.registration.RegistrationDtos.*;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa4.gateway.api.AadhaarOtpGateway;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.OtpInitiation;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.OtpVerification;
import org.noep.sa4.gateway.api.DigiLockerGateway;
import org.noep.sa4.gateway.api.GatewayException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One-time candidate onboarding: Aadhaar OTP authentication (mock UIDAI) → DigiLocker verified profile
 * (mock) → candidate review and confirmation → profile + permanent NEID.
 *
 * <p>Methods use {@code noRollbackFor = ApiException.class} so that failed attempts (wrong OTP, denied
 * consent, ...) are still persisted in the verification history before the error is returned.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RegistrationService {

    private static final String UIDAI = "UIDAI";
    private static final String DIGILOCKER = "DIGILOCKER";

    private final RegistrationSessionRepository sessions;
    private final IdentityVerificationRepository verifications;
    private final CandidateRepository candidates;
    private final CandidateAuthRepository candidateAuth;
    private final ConsentService consents;
    private final ConsentRepository consentRepository;
    private final NeidGenerator neidGenerator;
    private final AadhaarOtpGateway aadhaar;
    private final DigiLockerGateway digiLocker;
    private final NotificationService notifications;
    private final PasswordEncoder encoder;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final NoepProperties props;
    private final ObjectMapper mapper;

    // ---------------- Step 1-2: initiate + Aadhaar OTP ----------------

    @Transactional(noRollbackFor = ApiException.class)
    public SessionView initiate(InitiateRequest req) {
        String mobile = req.mobile();
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        Duration window = Duration.ofMinutes(props.rateLimit().otpWindowMinutes());
        rateLimiter.check("otp:ip:" + RequestContext.clientIp(), props.rateLimit().otpPerIp(), window);
        rateLimiter.check("otp:mobile:" + mobile, props.rateLimit().otpPerMobile(), window);

        if (candidates.existsByMobile(mobile) || candidates.existsByEmail(email)) {
            audit.record("REGISTRATION_BLOCKED_EXISTING_CONTACT", "REGISTRATION", null, "mobile=" + Masking.mobile(mobile));
            throw ApiException.conflict("ALREADY_REGISTERED",
                    "An account with this mobile number or e-mail already exists. Please log in instead.");
        }

        Instant now = Instant.now();
        RegistrationSession s = new RegistrationSession();
        s.setId(UUID.randomUUID().toString());
        s.setMobile(mobile);
        s.setEmail(email);
        s.setClientIp(RequestContext.clientIp());
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        s.setExpiresAt(now.plus(Duration.ofMinutes(props.registration().sessionTtlMinutes())));
        s.setStatus(RegistrationStatus.OTP_SENT);
        s = sessions.save(s); // assigned id => merge; keep working on the managed instance

        consents.record(ConsentService.AADHAAR_EKYC,
                "Aadhaar OTP authentication to verify my identity for one-time NOEP registration", UIDAI, true,
                null, s.getId(), null);

        OtpInitiation otp;
        try {
            otp = aadhaar.initiateOtp(req.identityNumber());
        } catch (GatewayException e) {
            fail(s, "UIDAI_UNAVAILABLE");
            throw providerError(e, "Identity verification service");
        }
        switch (otp.status()) {
            case INVALID_IDENTITY_NUMBER -> {
                fail(s, "INVALID_IDENTITY_NUMBER");
                throw ApiException.badRequest("INVALID_IDENTITY_NUMBER",
                        "The identity number is not valid. Use one of the sample identity numbers (starting with 9999).");
            }
            case IDENTITY_NOT_FOUND -> {
                fail(s, "IDENTITY_NOT_FOUND");
                throw ApiException.unprocessable("IDENTITY_NOT_FOUND", "No identity record was found for this number.");
            }
            default -> { }
        }
        s.setOtpTxnId(otp.transactionId());
        audit.record("REGISTRATION_OTP_SENT", "REGISTRATION", s.getId(), "mobile=" + Masking.mobile(mobile));
        return view(s, otp.devHint(), otp.expiresAt(), otp.maskedMobile());
    }

    @Transactional(noRollbackFor = ApiException.class)
    public SessionView verifyOtp(String id, VerifyOtpRequest req) {
        RegistrationSession s = active(id, RegistrationStatus.OTP_SENT);
        OtpVerification r;
        try {
            r = aadhaar.verifyOtp(s.getOtpTxnId(), req.otp());
        } catch (GatewayException e) {
            throw providerError(e, "Identity verification service");
        }
        if (r.status() != AadhaarOtpGateway.VerificationStatus.SUCCESS) {
            recordVerification(s, "FAILED", null, null, r.status().name());
            switch (r.status()) {
                case INVALID_OTP -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OTP",
                        "The OTP is incorrect. " + r.attemptsRemaining() + " attempt(s) remaining.",
                        Map.of("attemptsRemaining", r.attemptsRemaining()));
                case EXPIRED -> {
                    fail(s, "OTP_EXPIRED");
                    throw new ApiException(HttpStatus.GONE, "OTP_EXPIRED", "The OTP has expired. Please start again.");
                }
                case ATTEMPTS_EXCEEDED -> {
                    fail(s, "OTP_ATTEMPTS_EXCEEDED");
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_ATTEMPTS_EXCEEDED",
                            "Too many incorrect OTP attempts. Please start again later.");
                }
                default -> {
                    fail(s, "OTP_TRANSACTION_INVALID");
                    throw ApiException.badRequest("OTP_TRANSACTION_INVALID", "This OTP request is no longer valid. Please start again.");
                }
            }
        }

        String identityHash = Hashing.hmacSha256Hex(props.security().identityPepper(), r.uidToken());
        if (candidates.existsByIdentityHash(identityHash)) {
            recordVerification(s, "FAILED", r.verificationRef(), r.maskedIdentityRef(), "DUPLICATE_IDENTITY");
            fail(s, "DUPLICATE_IDENTITY");
            audit.record("DUPLICATE_REGISTRATION_BLOCKED", "REGISTRATION", s.getId(), "identity=" + r.maskedIdentityRef());
            throw ApiException.conflict("DUPLICATE_IDENTITY",
                    "This identity is already registered on NOEP. Please log in with your NEID or e-mail.");
        }
        recordVerification(s, "SUCCESS", r.verificationRef(), r.maskedIdentityRef(), null);
        s.setIdentityHash(identityHash);
        s.setProviderUidToken(r.uidToken());
        s.setMaskedIdentityRef(r.maskedIdentityRef());
        s.setVerificationRef(r.verificationRef());
        s.setStatus(RegistrationStatus.OTP_VERIFIED);
        s.setUpdatedAt(Instant.now());
        audit.record("IDENTITY_VERIFIED", "REGISTRATION", s.getId(), "ref=" + r.verificationRef());
        notifications.notify(null, "SMS", "IDENTITY_VERIFIED", s.getMobile(), Map.of("verificationRef", r.verificationRef()));
        return view(s, null, null, null);
    }

    // ---------------- Step 3: DigiLocker profile ----------------

    @Transactional(noRollbackFor = ApiException.class)
    public AuthorizationView startDigiLocker(String id) {
        RegistrationSession s = active(id, RegistrationStatus.OTP_VERIFIED);
        String state = Refs.token().substring(0, 24);
        DigiLockerGateway.AuthorizationRequest a;
        try {
            a = digiLocker.startAuthorization(DigiLockerGateway.Scope.PROFILE, s.getProviderUidToken(), state);
        } catch (GatewayException e) {
            throw providerError(e, "DigiLocker");
        }
        s.setDigilockerState(state);
        s.setUpdatedAt(Instant.now());
        return new AuthorizationView(a.authorizationUrl(), state);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public SessionView digiLockerCallback(String id, DigiLockerCallbackRequest req) {
        RegistrationSession s = active(id, RegistrationStatus.OTP_VERIFIED);
        if (s.getDigilockerState() == null || !Hashing.constantTimeEquals(s.getDigilockerState(), req.state())) {
            throw ApiException.badRequest("STATE_MISMATCH", "The DigiLocker response does not match this registration.");
        }
        s.setDigilockerState(null);
        String purpose = "Share my verified name, date of birth and gender from DigiLocker to create my NOEP profile";
        if (req.error() != null || req.code() == null) {
            consents.record(ConsentService.DIGILOCKER_PROFILE, purpose, DIGILOCKER, false, null, s.getId(), null);
            throw ApiException.unprocessable("DIGILOCKER_CONSENT_DENIED",
                    "You cancelled the DigiLocker request. Your profile cannot be created without it; you can try again.");
        }
        DigiLockerGateway.VerifiedProfile profile;
        try {
            DigiLockerGateway.AccessToken token = digiLocker.exchangeCode(req.code(), req.state());
            profile = digiLocker.fetchProfile(token.token());
        } catch (GatewayException e) {
            audit.record("DIGILOCKER_PROFILE_FAILED", "REGISTRATION", s.getId(), "type=" + e.getType());
            throw providerError(e, "DigiLocker");
        }
        consents.record(ConsentService.DIGILOCKER_PROFILE, purpose, DIGILOCKER, true, null, s.getId(), null);
        if (!profile.maskedIdentityRef().equals(s.getMaskedIdentityRef())) {
            fail(s, "IDENTITY_MISMATCH");
            throw ApiException.conflict("IDENTITY_MISMATCH",
                    "The DigiLocker account belongs to a different person than the verified identity.");
        }
        try {
            s.setProfileJson(mapper.writeValueAsString(Map.of(
                    "name", profile.name(), "dateOfBirth", profile.dateOfBirth().toString(), "gender", profile.gender(),
                    "maskedIdentityRef", profile.maskedIdentityRef(), "digiLockerId", profile.digiLockerId())));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        s.setStatus(RegistrationStatus.PROFILE_FETCHED);
        s.setUpdatedAt(Instant.now());
        audit.record("DIGILOCKER_PROFILE_FETCHED", "REGISTRATION", s.getId(), null);
        return view(s, null, null, null);
    }

    // ---------------- Step 4: confirm + create profile + NEID ----------------

    @Transactional(noRollbackFor = ApiException.class)
    public CompletionView complete(String id, CompleteRequest req) {
        RegistrationSession s = sessions.findById(id).orElseThrow(() -> ApiException.notFound("Registration"));
        if (s.getStatus() == RegistrationStatus.COMPLETED && s.getCandidateId() != null) {
            CandidateProfile existing = candidates.findById(s.getCandidateId()).orElseThrow();
            return new CompletionView(existing.getNeid(), existing.getFullName(), existing.getCreatedAt(),
                    "Registration was already completed.");
        }
        active(id, RegistrationStatus.PROFILE_FETCHED);
        validatePassword(req.password());
        if (candidates.existsByIdentityHash(s.getIdentityHash())) {
            fail(s, "DUPLICATE_IDENTITY");
            throw ApiException.conflict("DUPLICATE_IDENTITY", "This identity is already registered on NOEP.");
        }
        if (candidates.existsByMobile(s.getMobile()) || candidates.existsByEmail(s.getEmail())) {
            fail(s, "DUPLICATE_CONTACT");
            throw ApiException.conflict("ALREADY_REGISTERED", "An account with this mobile number or e-mail already exists.");
        }

        Map<String, String> p = readProfile(s);
        Instant now = Instant.now();
        CandidateProfile c = new CandidateProfile();
        c.setNeid(neidGenerator.next());
        c.setFullName(p.get("name"));
        c.setDateOfBirth(LocalDate.parse(p.get("dateOfBirth")));
        c.setGender(p.get("gender"));
        c.setCategory(Category.valueOf(req.category()));
        c.setPwd(req.pwd());
        c.setEmail(s.getEmail());
        c.setMobile(s.getMobile());
        c.setIdentityHash(s.getIdentityHash());
        c.setMaskedIdentityRef(s.getMaskedIdentityRef());
        c.setDigilockerRef(p.get("digiLockerId"));
        c.setIdentityVerified(true);
        c.setProfileSource("DIGILOCKER");
        c.setStatus("ACTIVE");
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        try {
            candidates.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("DUPLICATE_IDENTITY", "This identity or contact is already registered.");
        }
        CandidateAuth auth = new CandidateAuth();
        auth.setCandidateId(c.getId());
        auth.setPasswordHash(encoder.encode(req.password()));
        auth.setPasswordUpdatedAt(now);
        candidateAuth.save(auth);

        verifications.linkToCandidate(s.getId(), c.getId());
        consentRepository.linkToCandidate(s.getId(), c.getId());
        consents.record(ConsentService.NOTIFICATIONS, "Receive SMS/e-mail updates about my registration and applications",
                "NOEP", req.notificationConsent(), c.getId(), s.getId(), null);

        s.setStatus(RegistrationStatus.COMPLETED);
        s.setCandidateId(c.getId());
        s.setProfileJson(null);
        s.setProviderUidToken(null);
        s.setUpdatedAt(now);

        audit.recordAs("CANDIDATE", c.getNeid(), "CANDIDATE_REGISTERED", "CANDIDATE", c.getId(), "neid=" + c.getNeid());
        notifications.notify(c.getId(), "EMAIL", "REGISTRATION_CONFIRMED", c.getEmail(),
                Map.of("name", c.getFullName(), "neid", c.getNeid()));
        notifications.notify(c.getId(), "SMS", "NEID_GENERATED", c.getMobile(), Map.of("neid", c.getNeid()));
        return new CompletionView(c.getNeid(), c.getFullName(), now,
                "Registration complete. Use your NEID for every examination application.");
    }

    @Transactional(readOnly = true)
    public SessionView get(String id) {
        RegistrationSession s = sessions.findById(id).orElseThrow(() -> ApiException.notFound("Registration"));
        return view(s, null, null, null);
    }

    // ---------------- helpers ----------------

    private RegistrationSession active(String id, RegistrationStatus expected) {
        RegistrationSession s = sessions.findById(id).orElseThrow(() -> ApiException.notFound("Registration"));
        if (s.getStatus() == RegistrationStatus.FAILED) {
            throw ApiException.conflict("REGISTRATION_CLOSED", "This registration attempt has ended (" + s.getFailureReason()
                    + "). Please start again.");
        }
        if (Instant.now().isAfter(s.getExpiresAt())) {
            fail(s, "SESSION_EXPIRED");
            throw new ApiException(HttpStatus.GONE, "REGISTRATION_EXPIRED", "This registration session expired. Please start again.");
        }
        if (s.getStatus() != expected) {
            throw ApiException.conflict("INVALID_STEP", "This step is not allowed now (current step: " + s.getStatus() + ").");
        }
        return s;
    }

    private void fail(RegistrationSession s, String reason) {
        s.setStatus(RegistrationStatus.FAILED);
        s.setFailureReason(reason);
        s.setProviderUidToken(null);
        s.setProfileJson(null);
        s.setUpdatedAt(Instant.now());
        sessions.save(s);
    }

    private void recordVerification(RegistrationSession s, String status, String ref, String masked, String reason) {
        IdentityVerification v = new IdentityVerification();
        v.setRegistrationSessionId(s.getId());
        v.setProvider(UIDAI);
        v.setMethod("AADHAAR_OTP");
        v.setStatus(status);
        v.setVerificationRef(ref);
        v.setMaskedIdentityRef(masked);
        v.setFailureReason(reason);
        v.setVerifiedAt(Instant.now());
        verifications.save(v);
    }

    static void validatePassword(String pw) {
        boolean ok = pw.length() >= 10 && pw.chars().anyMatch(Character::isUpperCase)
                && pw.chars().anyMatch(Character::isLowerCase) && pw.chars().anyMatch(Character::isDigit)
                && pw.chars().anyMatch(ch -> !Character.isLetterOrDigit(ch));
        if (!ok) {
            throw ApiException.badRequest("WEAK_PASSWORD",
                    "Password must be at least 10 characters and include upper-case, lower-case, a digit and a symbol.");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> readProfile(RegistrationSession s) {
        try {
            return mapper.readValue(s.getProfileJson(), Map.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private SessionView view(RegistrationSession s, String devHint, Instant otpExpiresAt, String maskedMobile) {
        ProfileView profile = null;
        if (s.getProfileJson() != null) {
            Map<String, String> p = readProfile(s);
            profile = new ProfileView(p.get("name"), LocalDate.parse(p.get("dateOfBirth")), p.get("gender"),
                    p.get("maskedIdentityRef"), "DigiLocker (verified)");
        }
        return new SessionView(s.getId(), s.getStatus().name(), maskedMobile != null ? maskedMobile : Masking.mobile(s.getMobile()),
                Masking.email(s.getEmail()), s.getMaskedIdentityRef(), s.getVerificationRef(), s.getExpiresAt(), profile,
                props.mock().exposeDevHints() ? devHint : null, otpExpiresAt, s.getFailureReason());
    }

    static ApiException providerError(GatewayException e, String what) {
        return switch (e.getType()) {
            case TIMEOUT -> new ApiException(HttpStatus.GATEWAY_TIMEOUT, "PROVIDER_TIMEOUT",
                    what + " did not respond in time. Please try again.");
            case ACCESS_DENIED -> ApiException.unprocessable("PROVIDER_ACCESS_DENIED", what + " denied access.");
            case INVALID_REQUEST -> ApiException.badRequest("PROVIDER_REJECTED", what + " rejected the request. Please start again.");
            case NOT_FOUND -> ApiException.unprocessable("PROVIDER_NOT_FOUND", what + " could not find the requested record.");
            default -> new ApiException(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR",
                    what + " is temporarily unavailable. Please try again later.");
        };
    }
}
