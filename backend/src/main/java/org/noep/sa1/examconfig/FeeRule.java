package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A concession on the base fee. conditionType: CATEGORY (value = GEN/OBC/...), GENDER (value = F/M/T),
 * PWD (value = true). adjustmentType: WAIVE (fee 0), PERCENT_OFF (value = percent), FIXED_FEE (value = paise).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "fee_rule")
public class FeeRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    private String ruleCode;
    private String description;
    private String conditionType;
    private String conditionValue;
    private String adjustmentType;
    private long adjustmentValue;
}
