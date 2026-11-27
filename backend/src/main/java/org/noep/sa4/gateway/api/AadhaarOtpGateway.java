package org.noep.sa4.gateway.api;

import java.time.Instant;

/**
 * Aadhaar OTP authentication (UIDAI, via an AUA/ASA). Returns only Yes/No style results plus a
 * provider token; personal details come from DigiLocker. The identity number is passed through
 * transiently and must never be stored or logged by callers.
 */
public interface AadhaarOtpGateway {

    OtpInitiation initiateOtp(String identityNumber);

    OtpVerification verifyOtp(String transactionId, String otp);

    enum InitiationStatus { OTP_SENT, IDENTITY_NOT_FOUND, INVALID_IDENTITY_NUMBER }

    record OtpInitiation(InitiationStatus status, String transactionId, String maskedMobile, Instant expiresAt,
                         String devHint) {}

    enum VerificationStatus { SUCCESS, INVALID_OTP, EXPIRED, ATTEMPTS_EXCEEDED, TXN_NOT_FOUND }

    /**
     * @param uidToken          stable, provider-issued token for the person (not the identity number)
     * @param maskedIdentityRef e.g. XXXX-XXXX-0001
     */
    record OtpVerification(VerificationStatus status, String uidToken, String maskedIdentityRef,
                           String verificationRef, Instant verifiedAt, int attemptsRemaining) {}
}
