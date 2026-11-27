package org.noep.sa1.candidate;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.noep.sa1.examconfig.model.Category;

import java.time.Instant;
import java.time.LocalDate;

/** One verified person = one profile = one permanent NEID. */
@Getter
@Setter
@Entity
@Table(name = "candidate_profile")
public class CandidateProfile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String neid;
    private String fullName;
    private LocalDate dateOfBirth;
    private String gender;
    @Enumerated(EnumType.STRING)
    private Category category;
    private boolean pwd;
    private String email;
    private String mobile;
    /** HMAC(pepper, provider UID token): detects duplicate registrations without storing any identity number. */
    private String identityHash;
    private String maskedIdentityRef;
    private String digilockerRef;
    private boolean identityVerified;
    private String profileSource;
    private String status;
    private Instant createdAt;
    private Instant updatedAt;
}
