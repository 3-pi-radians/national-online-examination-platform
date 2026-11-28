package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_delivery_config")
public class DeliveryConfig {
    @Id
    private String examCode;
    private int reportingOpensMinutes;
    private int lateEntryMinutes;
    private boolean proctoringEnabled;
    private String updatedBy;
    private Instant updatedAt;
}
