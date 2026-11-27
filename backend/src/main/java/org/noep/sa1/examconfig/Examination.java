package org.noep.sa1.examconfig;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.noep.sa1.examconfig.model.QualificationLevel;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Entity
@Table(name = "examination")
public class Examination {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String code;
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "exam_body_id")
    private ExamBody examBody;
    private String seriesCode;
    private String name;
    private String description;
    private String eligibilitySummary;
    @Enumerated(EnumType.STRING)
    private QualificationLevel requiredQualification;
    private String instructions;
    private Instant applicationOpenAt;
    private Instant applicationCloseAt;
    private long baseFeePaise;
    private boolean published;
    private boolean allowMultipleApplications;
    /** 0 = no paper choice; otherwise a candidate selects 1..maxPapers papers. */
    private int maxPapers;
    /** When true the (concession-adjusted) fee is charged once per selected paper. */
    private boolean feePerPaper;
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private long version;

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("language")
    private List<ExamLanguage> languages = new ArrayList<>();

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("cityName")
    private List<ExamCity> cities = new ArrayList<>();

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ExamRequiredDocument> requiredDocuments = new ArrayList<>();

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<FeeRule> feeRules = new ArrayList<>();

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder")
    private List<ExamPaper> papers = new ArrayList<>();

    @OneToMany(mappedBy = "exam", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder")
    private List<ExamShift> shifts = new ArrayList<>();

    public boolean hasPapers() {
        return maxPapers > 0 && papers.stream().anyMatch(ExamPaper::isActive);
    }

    public boolean isApplicationWindowOpen(Instant now) {
        return published && !now.isBefore(applicationOpenAt) && now.isBefore(applicationCloseAt);
    }
}
