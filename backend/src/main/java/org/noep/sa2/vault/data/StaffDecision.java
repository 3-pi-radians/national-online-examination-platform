package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_staff_decision (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_staff_decision")
public class StaffDecision {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long staffId;
    private String action;
    private String fromStatus;
    private String toStatus;
    private String remarks;
    private String actor;
    private Instant decidedAt;
}
