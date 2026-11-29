package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_exam_config")
public class ExamConfig {
    @Id
    private String examCode;
    private boolean moderationRequired;
    private Instant evaluationDeadline;
    private String normalisationMethod;
    private String tieBreak;
    private int challengeFeePaise;
    private String updatedBy;
    private Instant updatedAt;
}
