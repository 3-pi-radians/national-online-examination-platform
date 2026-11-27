package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One sitting of an examination stage (e.g. GATE "S1", 1 Feb 2027 09:30, 180 minutes). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "exam_shift")
public class ExamShift {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exam_id")
    private Examination exam;
    private String code;
    private String stage;
    private Instant startsAt;
    private int durationMinutes;
    private int sortOrder;
    private boolean active = true;
}
