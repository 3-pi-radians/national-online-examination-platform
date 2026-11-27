package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_distribution_bundle (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_distribution_bundle")
public class DistributionBundle {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String bundleRef;
    private Long ceremonyId;
    private Long paperVersionId;
    private String setLabel;
    private String centreCity;
    private String shiftCode;
    private Instant shiftStartsAt;
    @Basic(fetch = FetchType.LAZY)
    private byte[] iv;
    @Basic(fetch = FetchType.LAZY)
    private byte[] ciphertext;
    private String ciphertextSha256;
    private String manifestJson;
    @Enumerated(EnumType.STRING)
    private BundleStatus status;
    private Instant createdAt;
    private Instant dispatchedAt;
    private Instant acknowledgedAt;
    private String receiverRef;
    private String ackDetail;
}
