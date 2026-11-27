package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_question_version (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_question_version")
public class QuestionVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long questionId;
    private int versionNo;
    @Enumerated(EnumType.STRING)
    private QuestionType questionType;
    @Enumerated(EnumType.STRING)
    private Difficulty difficulty;
    private BigDecimal marks;
    private BigDecimal negativeMarks;
    private String language;
    private String tags;
    private int estSeconds;
    @Enumerated(EnumType.STRING)
    private EvaluationMode evaluationMode;
    private String bodyJson;
    private String contentHash;
    @Enumerated(EnumType.STRING)
    private QuestionStatus status;
    private Long createdBy;
    private Instant createdAt;
    private Instant submittedAt;
    private Long moderatorId;
    private Instant decidedAt;
    @Version
    private long version;
}
