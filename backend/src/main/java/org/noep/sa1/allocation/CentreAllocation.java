package org.noep.sa1.allocation;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "centre_allocation")
public class CentreAllocation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String allocationRef;
    private Long applicationId;
    private Long candidateId;
    private Long examId;
    private Long centreId;
    private Long labId;
    private Long shiftId;
    private int seatNo;
    private Integer preferenceRank;
    private String method;
    private String status;
    private String activeKey;
    private String seatKey;
    private Long runId;
    private String reason;
    private String createdBy;
    private Instant createdAt;
    private Instant endedAt;
    private String endReason;
    @Version
    private long version;
}
