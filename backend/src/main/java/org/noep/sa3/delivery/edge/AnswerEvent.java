package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_answer_event")
public class AnswerEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String eventId;
    private Long sessionId;
    private long seq;
    private String questionKey;
    private String answerEnc;
    private boolean marked;
    private boolean applied;
    private Instant clientTime;
    private Instant receivedAt;
    private Instant cloudSyncedAt;
}
