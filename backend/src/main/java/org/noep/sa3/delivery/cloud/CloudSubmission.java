package org.noep.sa3.delivery.cloud;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_cloud_submission")
public class CloudSubmission {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String sessionRef;
    private String centreCode;
    private String examCode;
    private String neid;
    private long finalSeq;
    private String snapshotJson;
    private String sha256;
    private Instant receivedAt;
    @Column(name = "sa4_status")
    private String sa4Status;
    @Column(name = "sa4_receipt")
    private String sa4Receipt;
    @Column(name = "sa4_delivered_at")
    private Instant sa4DeliveredAt;
    @Column(name = "sa4_error")
    private String sa4Error;
}
