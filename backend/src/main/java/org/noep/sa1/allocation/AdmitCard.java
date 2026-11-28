package org.noep.sa1.allocation;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "admit_card")
public class AdmitCard {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String cardNo;
    private Long allocationId;
    private Long applicationId;
    private Long candidateId;
    private String status;
    private String activeKey;
    private String tokenId;
    private Instant issuedAt;
    private Instant revokedAt;
    private String revokeReason;
}
