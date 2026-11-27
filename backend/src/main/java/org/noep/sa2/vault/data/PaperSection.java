package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper_section (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper_section")
public class PaperSection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long paperSetId;
    private String sectionCode;
    private String title;
    private String instructions;
    private Integer attemptCount;
    private int sortOrder;
}
