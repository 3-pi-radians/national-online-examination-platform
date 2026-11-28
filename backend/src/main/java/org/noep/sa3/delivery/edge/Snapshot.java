package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_snapshot")
public class Snapshot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private String snapshotJson;
    private String sha256;
    private long finalSeq;
    private Instant createdAt;
    private Instant cloudSyncedAt;
}
