package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "exam_city")
public class ExamCity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    private String cityName;
    private String stateName;
    private boolean active = true;

    public ExamCity(Examination exam, String cityName, String stateName, boolean active) {
        this.exam = exam;
        this.cityName = cityName;
        this.stateName = stateName;
        this.active = active;
    }
}
