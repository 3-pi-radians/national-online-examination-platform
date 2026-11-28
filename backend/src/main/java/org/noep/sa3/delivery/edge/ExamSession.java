package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_session")
public class ExamSession {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String sessionRef;
    private Long checkinId;
    private Long candidateId;
    private String examCode;
    private String centreCode;
    private String bundleRef;
    private String status;
    private Instant startsAt;
    private Instant endsAt;
    private int extraMinutes;
    private Instant startedAt;
    private Instant lastSeenAt;
    private int resumeCount;
    private long lastSeq;
    private Instant submittedAt;
    private String submitMode;
    private Long finalSeq;
    @Version
    private long version;
}
