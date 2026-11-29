package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_cutoff")
public class Cutoff {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String examCode;
    private String category;
    private String sectionCode;
    private BigDecimal minMarks;
}
