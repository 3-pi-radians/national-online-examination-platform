package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_item")
public class Item {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sheetId;
    private String questionKey;
    private String sectionCode;
    @Column(name = "q_type")
    private String qType;
    private String mode;
    private BigDecimal maxMarks;
    private BigDecimal negMarks;
    private String answerJson;
    private BigDecimal awarded;
    private String outcome;
    private Integer keyVersion;
}
