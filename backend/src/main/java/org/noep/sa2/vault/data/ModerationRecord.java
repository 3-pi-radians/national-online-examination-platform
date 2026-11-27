package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_moderation_record (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_moderation_record")
public class ModerationRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String targetType;
    private Long targetId;
    private Long actorId;
    private String decision;
    private String comment;
    private String checklist;
    private Instant recordedAt;
}
