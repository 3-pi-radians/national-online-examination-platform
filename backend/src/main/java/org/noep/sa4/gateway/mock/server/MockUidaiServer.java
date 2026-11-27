package org.noep.sa4.gateway.mock.server;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Refs;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.InitiationStatus;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.OtpInitiation;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.OtpVerification;
import org.noep.sa4.gateway.api.AadhaarOtpGateway.VerificationStatus;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Simulated UIDAI authentication service. OTPs are not random in the mock: every OTP equals the
 * configured test OTP (noep.mock.uidai.test-otp). OTP transactions expire and allow a limited number
 * of attempts, exactly like the real service.
 */
@Slf4j
@Component
@ConditionalOnMockProviders
public class MockUidaiServer {

    private static final Pattern SYNTHETIC = Pattern.compile("9999\\d{8}");

    private final SyntheticIdentityRegistry registry;
    private final NoepProperties.Mock.Uidai config;
    private final MockMessagingServer messaging;
    private final Map<String, Txn> txns = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    private static final class Txn {
        final String identityNumber;
        final Instant expiresAt;
        int attempts;
        boolean used;

        Txn(String identityNumber, Instant expiresAt) {
            this.identityNumber = identityNumber;
            this.expiresAt = expiresAt;
        }
    }

    public MockUidaiServer(SyntheticIdentityRegistry registry, NoepProperties props, MockMessagingServer messaging) {
        this.registry = registry;
        this.config = props.mock().uidai();
        this.messaging = messaging;
    }

    public OtpInitiation generateOtp(String identityNumber, boolean includeDevHint) {
        if (identityNumber == null || !SYNTHETIC.matcher(identityNumber).matches()) {
            return new OtpInitiation(InitiationStatus.INVALID_IDENTITY_NUMBER, null, null, null, null);
        }
        var persona = registry.byIdentityNumber(identityNumber);
        if (persona.isEmpty()) {
            return new OtpInitiation(InitiationStatus.IDENTITY_NOT_FOUND, null, null, null, null);
        }
        if ("PROVIDER_ERROR".equals(persona.get().uidaiBehaviour())) {
            throw new GatewayException(GatewayException.Type.PROVIDER_ERROR, "UIDAI",
                    "UIDAI service unavailable (error K-100)");
        }
        String txnId = "UIDAI-TXN-" + Refs.digits(12);
        Instant expires = clock.instant().plusSeconds(config.otpTtlSeconds());
        txns.put(txnId, new Txn(identityNumber, expires));
        String mobile = persona.get().mobile();
        messaging.record("SMS", "UIDAI → " + mobile, null,
                "Your Aadhaar OTP is " + config.testOtp() + ". Valid for "
                        + (config.otpTtlSeconds() / 60) + " minutes. Txn " + txnId, true);
        log.info("Mock UIDAI OTP generated txn={}", txnId);
        return new OtpInitiation(InitiationStatus.OTP_SENT, txnId, "******" + mobile.substring(6), expires,
                includeDevHint ? "Test OTP: " + config.testOtp() : null);
    }

    public OtpVerification verify(String txnId, String otp) {
        Txn txn = txnId == null ? null : txns.get(txnId);
        if (txn == null || txn.used) {
            return result(VerificationStatus.TXN_NOT_FOUND, 0);
        }
        synchronized (txn) {
            if (clock.instant().isAfter(txn.expiresAt)) {
                return result(VerificationStatus.EXPIRED, 0);
            }
            if (txn.attempts >= config.maxAttempts()) {
                return result(VerificationStatus.ATTEMPTS_EXCEEDED, 0);
            }
            txn.attempts++;
            if (!config.testOtp().equals(otp)) {
                int remaining = config.maxAttempts() - txn.attempts;
                return result(remaining <= 0 ? VerificationStatus.ATTEMPTS_EXCEEDED : VerificationStatus.INVALID_OTP, remaining);
            }
            txn.used = true;
        }
        var persona = registry.byIdentityNumber(txn.identityNumber).orElseThrow();
        return new OtpVerification(VerificationStatus.SUCCESS, persona.uidToken(), persona.maskedIdentityRef(),
                "UIDAI-AUTH-" + Refs.digits(14), clock.instant(), config.maxAttempts() - txn.attempts);
    }

    private static OtpVerification result(VerificationStatus status, int remaining) {
        return new OtpVerification(status, null, null, null, null, Math.max(remaining, 0));
    }

    /** Test support: simulate the passage of time. */
    public void setClock(Clock clock) {
        this.clock = clock;
    }
}
