package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_blueprint (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_blueprint")
public class Blueprint {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    private String examCode;
    private String paperCode;
    private boolean template;
    private Long createdBy;
    private Instant createdAt;
    private int latestVersionNo;
    @Version
    private long version;
}
