package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_blueprint_version (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_blueprint_version")
public class BlueprintVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long blueprintId;
    private int versionNo;
    private String specJson;
    private BigDecimal totalMarks;
    private int durationMinutes;
    private int setCount;
    private boolean valid;
    private String validationJson;
    private Long createdBy;
    private Instant createdAt;
}
