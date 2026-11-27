package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_question_translation (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_question_translation")
public class QuestionTranslation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long questionVersionId;
    private String language;
    private int revisionNo;
    private String bodyJson;
    @Enumerated(EnumType.STRING)
    private TranslationStatus status;
    private Long translatorId;
    private Instant createdAt;
    private Instant submittedAt;
    private Long reviewerId;
    private Instant decidedAt;
    @Version
    private long version;
}
