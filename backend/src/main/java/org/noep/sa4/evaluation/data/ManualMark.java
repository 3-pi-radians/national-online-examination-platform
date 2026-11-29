package org.noep.sa4.evaluation.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "ev_manual_mark")
public class ManualMark {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long assignmentId;
    private Long itemId;
    private BigDecimal marks;
    private String commentText;
    private Instant updatedAt;
}
