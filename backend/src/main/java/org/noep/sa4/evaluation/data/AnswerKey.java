package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_answer_key")
public class AnswerKey {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String keyRef;
    private String examCode;
    private String paperRef;
    private int paperVersion;
    private String setLabel;
    private int versionNo;
    private String source;
    @Column(name = "sa2_export_ref")
    private String sa2ExportRef;
    @Column(name = "sa2_revision")
    private Integer sa2Revision;
    private String status;
    private String keyJson;
    private String paperJson;
    private String sha256;
    private Instant challengeDeadline;
    private Instant publishedAt;
    private String publishedBy;
    private String notes;
    private Instant createdAt;
}
