package org.noep.sa1.candidate;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "candidate_auth")
public class CandidateAuth {
    @Id
    private Long candidateId;
    private String passwordHash;
    private int failedAttempts;
    private Instant lockedUntil;
    private Instant lastLoginAt;
    private Instant passwordUpdatedAt;
}
