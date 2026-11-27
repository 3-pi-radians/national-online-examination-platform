package org.noep.sa1.registration;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * Short-lived onboarding workflow. Holds the provider UID token and the DigiLocker profile only until
 * the candidate confirms; both are cleared when registration completes.
 */
@Getter
@Setter
@Entity
@Table(name = "registration_session")
public class RegistrationSession {
    @Id
    private String id;
    @Enumerated(EnumType.STRING)
    private RegistrationStatus status;
    private String mobile;
    private String email;
    private String otpTxnId;
    private String providerUidToken;
    private String identityHash;
    private String maskedIdentityRef;
    private String verificationRef;
    private String digilockerState;
    private String profileJson;
    private String failureReason;
    private Long candidateId;
    private String clientIp;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant expiresAt;
}
