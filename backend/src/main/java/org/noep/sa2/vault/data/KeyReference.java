package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_key_reference (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_key_reference")
public class KeyReference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String keyRef;
    @Enumerated(EnumType.STRING)
    private KeyPurpose purpose;
    private String kmsAlias;
    private int kmsKeyVersion;
    @Basic(fetch = FetchType.LAZY)
    private byte[] wrappedKey;
    private String status;
    private Instant createdAt;
    private Instant rewrappedAt;
}
