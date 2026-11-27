package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** Table pv_release_attempt (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_release_attempt")
public class ReleaseAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long ceremonyId;
    private Long actorId;
    private String outcome;
    private String reason;
    private Instant attemptedAt;
}
