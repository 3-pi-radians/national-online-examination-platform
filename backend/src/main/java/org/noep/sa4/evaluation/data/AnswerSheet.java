package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_answer_sheet")
public class AnswerSheet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String sheetRef;
    private String sessionRef;
    private String examCode;
    private String neid;
    private Long candidateId;
    private String applicationNo;
    private String centreCode;
    private String shiftCode;
    private String paperRef;
    private Integer paperVersion;
    private String setLabel;
    private Instant submittedAt;
    private Long finalSeq;
    private String snapshotJson;
    private String sha256;
    private Instant receivedAt;
    private String status;
    private String problem;
    private Long keyId;
    private BigDecimal rawTotal;
    private BigDecimal objectiveTotal;
    private BigDecimal manualTotal;
    private BigDecimal maxTotal;
    private Integer wrongCount;
    private Integer answered;
    private String sectionJson;
    private Instant evaluatedAt;
    @Version
    private long version;
}
