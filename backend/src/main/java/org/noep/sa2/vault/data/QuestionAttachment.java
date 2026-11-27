package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_question_attachment (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_question_attachment")
public class QuestionAttachment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long questionVersionId;
    private String fileName;
    private String contentType;
    private int sizeBytes;
    private String sha256;
    @Basic(fetch = FetchType.LAZY)
    private byte[] content;
    private Instant uploadedAt;
}
