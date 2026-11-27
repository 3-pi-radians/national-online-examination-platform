package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Table pv_paper_set (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_paper_set")
public class PaperSet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long paperVersionId;
    private String setLabel;
}
