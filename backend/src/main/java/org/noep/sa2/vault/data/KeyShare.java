package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Table pv_key_share (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_key_share")
public class KeyShare {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long ceremonyId;
    private Long custodianId;
    private int shareIndex;
    private int kmsKeyVersion;
    @Basic(fetch = FetchType.LAZY)
    private byte[] wrappedShare;
}
