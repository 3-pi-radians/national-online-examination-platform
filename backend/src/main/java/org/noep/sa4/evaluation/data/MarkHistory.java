package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_mark_history")
public class MarkHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sheetId;
    private Long itemId;
    private BigDecimal oldMarks;
    private BigDecimal newMarks;
    private String kind;
    private String reason;
    private String actor;
    private Instant at;
}
