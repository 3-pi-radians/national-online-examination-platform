package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_answer")
public class Answer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sessionId;
    private String questionKey;
    private String answerEnc;
    private boolean marked;
    private long seq;
    private String eventId;
    private Instant updatedAt;
}
