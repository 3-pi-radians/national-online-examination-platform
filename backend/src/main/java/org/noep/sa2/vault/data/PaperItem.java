package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper_item (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper_item")
public class PaperItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long sectionId;
    private int position;
    private Long questionVersionId;
    private BigDecimal marks;
    private BigDecimal negativeMarks;
}
