package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff_role (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff_role")
public class StaffRoleGrant {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long staffId;
    @Enumerated(EnumType.STRING)
    private StaffRole role;
    private boolean active;
    private String grantedBy;
    private Instant grantedAt;
    private Instant revokedAt;
}
