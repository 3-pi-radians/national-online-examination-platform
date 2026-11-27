package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A paper / subject a candidate can choose for an examination (e.g. GATE "CS – Computer Science"). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "exam_paper")
public class ExamPaper {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    private String code;
    private String name;
    private String stream;
    private int sortOrder;
    private boolean active = true;
}
