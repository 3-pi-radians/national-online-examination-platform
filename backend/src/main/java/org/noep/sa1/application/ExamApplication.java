package org.noep.sa1.application;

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
@Table(name = "exam_application")
public class ExamApplication {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    /** Assigned only on successful submission; distinct from the candidate's NEID. */
    private String applicationNumber;
    /** candidateId:examId (or with a random suffix when the exam allows multiple applications). */
    private String dedupeKey;
    private Long candidateId;
    private Long examId;
    @Enumerated(EnumType.STRING)
    private ApplicationStatus status;
    @Enumerated(EnumType.STRING)
    private QualificationLevel declaredQualification;
    private String examLanguage;
    private Instant documentsFetchedAt;
    private String digilockerState;
    private String eligibilityStatus;
    private boolean preferencesSaved;
    @Enumerated(EnumType.STRING)
    private PaymentStatus paymentStatus;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant submittedAt;
    @Version
    private long version;

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("priority")
    private List<CityPreference> cityPreferences = new ArrayList<>();

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("priority")
    private List<ApplicationPaper> papers = new ArrayList<>();

    public List<String> paperCodes() {
        return papers.stream().map(ApplicationPaper::getPaperCode).toList();
    }
}
