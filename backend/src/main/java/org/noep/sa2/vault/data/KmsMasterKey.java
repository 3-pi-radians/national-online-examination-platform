package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_kms_master_key (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_kms_master_key")
public class KmsMasterKey {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String alias;
    private int keyVersion;
    private String status;
    private Instant createdAt;
}
