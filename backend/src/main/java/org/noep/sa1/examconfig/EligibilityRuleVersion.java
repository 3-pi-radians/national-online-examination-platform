package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Immutable, versioned eligibility rule package for an exam. Exactly one version is active at a time. */
@Getter
@Setter
@Entity
@Table(name = "eligibility_rule_version")
public class EligibilityRuleVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    private int versionNo;
    private String rulesJson;
    private boolean active;
    private String createdBy;
    private Instant createdAt;
}
