package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_incident")
public class Incident {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String centreCode;
    private Long sessionId;
    private String kind;
    private String description;
    private String status;
    private String reportedBy;
    private Instant reportedAt;
    private String resolvedBy;
    private Instant resolvedAt;
    private String resolution;
}
