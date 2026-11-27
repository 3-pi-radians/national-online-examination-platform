package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper_review (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper_review")
public class PaperReview {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long paperVersionId;
    private Long actorId;
    private String action;
    private String comment;
    private Instant recordedAt;
}
