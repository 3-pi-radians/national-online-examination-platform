package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_result_entry")
public class ResultEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long versionId;
    private Long sheetId;
    private String neid;
    private Long candidateId;
    private String candidateName;
    private String category;
    private String shiftCode;
    private BigDecimal rawTotal;
    private BigDecimal normalised;
    private BigDecimal maxTotal;
    private BigDecimal objectiveTotal;
    private Integer wrongCount;
    private String sectionJson;
    private int overallRank;
    private int categoryRank;
    private boolean qualified;
    private String qualifyNote;
}
