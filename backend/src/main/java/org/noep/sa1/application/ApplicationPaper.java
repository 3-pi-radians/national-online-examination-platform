package org.noep.sa1.application;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A paper / subject the candidate chose for this application (e.g. GATE "CS"), in preference order. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "application_paper")
public class ApplicationPaper {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id")
    private ExamApplication application;
    private String paperCode;
    private int priority;

    public ApplicationPaper(ExamApplication application, String paperCode, int priority) {
        this.application = application;
        this.paperCode = paperCode;
        this.priority = priority;
    }
}
