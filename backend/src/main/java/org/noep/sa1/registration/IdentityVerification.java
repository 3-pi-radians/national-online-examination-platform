package org.noep.sa1.registration;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Every identity verification attempt (success or failure) – auditable verification history. */
@Getter
@Setter
@Entity
@Table(name = "identity_verification")
public class IdentityVerification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String registrationSessionId;
    private Long candidateId;
    private String provider;
    private String method;
    private String status;
    private String verificationRef;
    private String maskedIdentityRef;
    private String failureReason;
    private Instant verifiedAt;
}
