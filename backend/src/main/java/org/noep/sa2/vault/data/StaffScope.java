package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff_scope (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff_scope")
public class StaffScope {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long staffId;
    @Enumerated(EnumType.STRING)
    private ScopeType scopeType;
    private String scopeValue;
    private String grantedBy;
    private Instant grantedAt;
}
