package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_answer_key_export (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_answer_key_export")
public class AnswerKeyExport {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String exportRef;
    private Long paperVersionId;
    private int revisionNo;
    private String packageSha256;
    private String status;
    private String receiverRef;
    private Long exportedBy;
    private Instant exportedAt;
}
