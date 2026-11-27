package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper")
public class Paper {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String paperRef;
    private String examCode;
    private String examBodyCode;
    private String paperCode;
    private String title;
    private Long createdBy;
    private Instant createdAt;
    private int latestVersionNo;
    @Version
    private long version;
}
