package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_paper_bundle")
public class PaperBundle {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String bundleRef;
    private String ceremonyRef;
    private String examCode;
    private String paperRef;
    private int paperVersion;
    private String setLabel;
    private String centreCity;
    private String shiftCode;
    private Instant shiftStartsAt;
    private Instant releaseNotBefore;
    @Basic(fetch = FetchType.LAZY)
    private byte[] iv;
    @Basic(fetch = FetchType.LAZY)
    private byte[] ciphertext;
    private String ciphertextSha256;
    private String aad;
    private String manifestJson;
    private String status;
    private String integrityDetail;
    private Instant receivedAt;
    private Instant keyReceivedAt;
}
