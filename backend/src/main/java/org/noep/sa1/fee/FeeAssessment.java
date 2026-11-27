package org.noep.sa1.fee;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "fee_assessment")
public class FeeAssessment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long applicationId;
    private long baseFeePaise;
    private long discountPaise;
    private long finalFeePaise;
    private String appliedRule;
    private String breakdownJson;
    private Instant assessedAt;
    private boolean isCurrent;
}
