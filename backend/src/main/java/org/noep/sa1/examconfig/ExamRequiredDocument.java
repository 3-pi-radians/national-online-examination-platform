package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.noep.sa1.examconfig.model.DocType;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "exam_required_document")
public class ExamRequiredDocument {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    @Enumerated(EnumType.STRING)
    private DocType docType;
    private boolean mandatory;

    public ExamRequiredDocument(Examination exam, DocType docType, boolean mandatory) {
        this.exam = exam;
        this.docType = docType;
        this.mandatory = mandatory;
    }
}
