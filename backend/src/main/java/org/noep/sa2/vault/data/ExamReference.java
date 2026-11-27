package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_exam_reference (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_exam_reference")
public class ExamReference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String examCode;
    private String examName;
    private String examBodyCode;
    private String examBodyName;
    private String contractVersion;
    private String configJson;
    private String configHash;
    private Instant syncedAt;
    private String syncedBy;
}
