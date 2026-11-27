package org.noep.sa1.consent;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Immutable record of a consent decision (DPDP Act): who, what for, which provider, when, granted or not. */
@Getter
@Setter
@Entity
@Table(name = "consent_record")
public class ConsentRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String consentRef;
    private Long candidateId;
    private String registrationSessionId;
    private Long applicationId;
    private String consentType;
    private String purpose;
    private String provider;
    private boolean granted;
    private Instant recordedAt;
    private Instant withdrawnAt;
}
