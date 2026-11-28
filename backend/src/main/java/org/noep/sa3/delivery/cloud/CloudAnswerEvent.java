package org.noep.sa3.delivery.cloud;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_cloud_answer_event")
public class CloudAnswerEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String eventId;
    private String centreCode;
    private String sessionRef;
    private long seq;
    private String questionKey;
    private String payloadHash;
    private Instant receivedAt;
}
