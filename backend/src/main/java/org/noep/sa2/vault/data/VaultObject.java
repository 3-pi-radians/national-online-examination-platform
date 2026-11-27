package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_vault_object (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_vault_object")
public class VaultObject {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String objectRef;
    @Enumerated(EnumType.STRING)
    private Compartment compartment;
    @Enumerated(EnumType.STRING)
    private VaultObjectType objectType;
    private Long paperVersionId;
    private String setLabel;
    private int revisionNo;
    private Long keyReferenceId;
    @Basic(fetch = FetchType.LAZY)
    private byte[] iv;
    @Basic(fetch = FetchType.LAZY)
    private byte[] ciphertext;
    private String plaintextSha256;
    private String ciphertextSha256;
    private String revisionReason;
    private String createdBy;
    private Instant createdAt;
}
