package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_edge_node")
public class EdgeNode {
    @Id
    private String centreCode;
    private String city;
    private boolean cloudLinkUp;
    private Instant lastSyncAt;
    private String lastSyncError;
}
