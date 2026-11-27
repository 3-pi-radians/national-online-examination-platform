package org.noep.sa1.registration;

import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;

public final class RegistrationDtos {
    private RegistrationDtos() {}

    /** The identity number is used transiently for the OTP request and never stored or logged. */
    public record InitiateRequest(
            @NotBlank @Pattern(regexp = "[6-9]\\d{9}", message = "enter a valid 10-digit mobile number") String mobile,
            @NotBlank @Email @Size(max = 120) String email,
            @NotBlank @Pattern(regexp = "\\d{12}", message = "enter the 12-digit identity number") String identityNumber,
            @AssertTrue(message = "consent is required for identity verification") boolean consentToVerification) {
        @Override
        public String toString() {
            return "InitiateRequest[mobile=" + mobile + ", email=" + email + ", identityNumber=***]";
        }
    }

    public record VerifyOtpRequest(@NotBlank @Pattern(regexp = "\\d{6}", message = "OTP has 6 digits") String otp) {
        @Override
        public String toString() {
            return "VerifyOtpRequest[otp=***]";
        }
    }

    public record DigiLockerCallbackRequest(@NotBlank String state, String code, String error) {}

    public record CompleteRequest(
            @AssertTrue(message = "please confirm that the profile details are correct") boolean confirmProfile,
            @NotBlank @Pattern(regexp = "GEN|OBC|EWS|SC|ST") String category,
            boolean pwd,
            @NotBlank @Size(min = 10, max = 72) String password,
            @AssertTrue(message = "you must accept the terms") boolean acceptTerms,
            boolean notificationConsent) {
        @Override
        public String toString() {
            return "CompleteRequest[category=" + category + ", pwd=" + pwd + ", password=***]";
        }
    }

    public record ProfileView(String name, LocalDate dateOfBirth, String gender, String maskedIdentityRef,
                              String source) {}

    public record SessionView(String registrationId, String status, String maskedMobile, String maskedEmail,
                              String maskedIdentityRef, String verificationRef, Instant expiresAt,
                              ProfileView profile, String devHint, Instant otpExpiresAt, String failureReason) {}

    public record AuthorizationView(String authorizationUrl, String state) {}

    public record CompletionView(String neid, String name, Instant registeredAt, String message) {}
}
