package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff")
public class Staff {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String staffCode;
    private String fullName;
    private String email;
    private String phone;
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    private StaffStatus status;
    @Enumerated(EnumType.STRING)
    private StaffRole requestedRole;
    private String qualifications;
    private int experienceYears;
    private String experience;
    private String expertise;
    private String specialisation;
    private String languages;
    private String certifications;
    private String institution;
    private int failedLogins;
    private Instant lockedUntil;
    private Instant appliedAt;
    private Instant updatedAt;
    @Version
    private long version;
}
