package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_question (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_question")
public class Question {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String questionCode;
    private String subjectCode;
    private String topic;
    private String subtopic;
    private Long createdBy;
    private Instant createdAt;
    private int latestVersionNo;
    private Integer approvedVersionNo;
    private boolean archived;
    private int usageCount;
    @Version
    private long version;
}
