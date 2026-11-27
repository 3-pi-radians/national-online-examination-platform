package org.noep.sa1.application;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Ordered preference for an exam city. Not a centre allocation (that is SA2 scheduling). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "city_preference")
public class CityPreference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id")
    private ExamApplication application;
    private Long examCityId;
    private int priority;

    public CityPreference(ExamApplication application, Long examCityId, int priority) {
        this.application = application;
        this.examCityId = examCityId;
        this.priority = priority;
    }
}
