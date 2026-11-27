package org.noep.sa1.eligibility;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Stored decision, including the exact rule version used, so later rule changes never alter it. */
@Getter
@Setter
@Entity
@Table(name = "eligibility_evaluation")
public class EligibilityEvaluation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long applicationId;
    private Long ruleVersionId;
    private int ruleVersionNo;
    private String outcome;
    private String resultsJson;
    private Instant evaluatedAt;
    private String reviewStatus;
    private String reviewedBy;
    private Instant reviewedAt;
    private String reviewNote;
    private boolean isCurrent;
}
