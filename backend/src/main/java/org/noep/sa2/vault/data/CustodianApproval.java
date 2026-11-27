package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_custodian_approval (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_custodian_approval")
public class CustodianApproval {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long ceremonyId;
    private Long custodianId;
    private String decision;
    private String comment;
    private Instant decidedAt;
}
