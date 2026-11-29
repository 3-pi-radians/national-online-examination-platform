package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_assignment")
public class Assignment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sheetId;
    private String evaluator;
    private String status;
    private String activeKey;
    private String assignedBy;
    private Instant assignedAt;
    private Instant deadline;
    private Instant submittedAt;
    private String finalisedBy;
    private Instant finalisedAt;
    @Version
    private long version;
}
