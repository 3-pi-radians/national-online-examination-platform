package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_key_ceremony (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_key_ceremony")
public class KeyCeremony {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String ceremonyRef;
    private Long paperVersionId;
    private String purpose;
    private int threshold;
    private int custodianCount;
    private Instant releaseNotBefore;
    @Enumerated(EnumType.STRING)
    private CeremonyStatus status;
    private String releaseKeySha256;
    private Long createdBy;
    private Instant createdAt;
    private Instant releasedAt;
    private Long releasedBy;
    @Version
    private long version;
}
