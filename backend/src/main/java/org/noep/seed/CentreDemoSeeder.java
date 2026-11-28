package org.noep.seed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Hashing;
import org.noep.sa1.application.*;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.candidate.NeidGenerator;
import org.noep.sa1.centre.CentreService;
import org.noep.sa1.centre.CentreService.CentreInput;
import org.noep.sa1.centre.CentreService.LabInput;
import org.noep.sa1.centre.ExamCentreRepository;
import org.noep.sa1.examconfig.ExamCity;
import org.noep.sa1.examconfig.ExaminationRepository;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Examination centres for the M3 walk-through, plus (optionally) a small batch of synthetic GATE-27 candidates with
 * submitted applications and city preferences so that an allocation can be previewed immediately.
 * Idempotent: does nothing once any centre exists.
 */
@Slf4j
@Component
@Order(30)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "noep.seed", name = "enabled", havingValue = "true")
public class CentreDemoSeeder implements ApplicationRunner {

    private final ExamCentreRepository centreRepo;
    private final CentreService centres;
    private final ExaminationRepository exams;
    private final CandidateRepository candidates;
    private final ExamApplicationRepository applications;
    private final NumberSequences sequences;
    private final NeidGenerator neids;

    @Value("${noep.seed.allocation-sample-candidates:12}")
    private int sampleCandidates;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (centreRepo.count() > 0) return;
        centre("DEL-001", "Netaji Subhas Institute Test Centre", "Sector 3, Dwarka", "Delhi", "Delhi", "110078", 6, 6);
        centre("DEL-002", "Okhla Digital Examination Hub", "Okhla Industrial Area Phase II", "Delhi", "Delhi", "110020", 5);
        centre("MUM-001", "Andheri iON Digital Zone", "MIDC, Andheri East", "Mumbai", "Maharashtra", "400093", 4);
        centre("PUN-001", "Hinjewadi Assessment Centre", "Phase 1, Hinjewadi", "Pune", "Maharashtra", "411057", 6);
        centre("BLR-001", "Electronic City Test Centre", "Phase 1, Electronic City", "Bengaluru", "Karnataka", "560100", 5, 5);
        centre("HYD-001", "Gachibowli Online Exam Centre", "Financial District, Gachibowli", "Hyderabad", "Telangana", "500032", 4);
        centre("KNP-001", "Kalyanpur Digital Examination Centre", "GT Road, Kalyanpur", "Kanpur", "Uttar Pradesh", "208017", 3);
        centre("CHN-001", "Guindy Assessment Hall", "Industrial Estate, Guindy", "Chennai", "Tamil Nadu", "600032", 4);
        approveAll();
        centre("KOL-001", "Salt Lake Sector V Test Centre", "Sector V, Salt Lake", "Kolkata", "West Bengal", "700091", 8);  // left pending
        log.info("Seeded examination centres (8 active, 1 awaiting approval)");
        if (sampleCandidates > 0) sampleApplications();
    }

    private void centre(String code, String name, String address, String city, String state, String pin, int... labSeats) {
        List<LabInput> labs = new java.util.ArrayList<>();
        for (int i = 0; i < labSeats.length; i++) labs.add(new LabInput(null, "LAB-" + (char) ('A' + i), labSeats[i], true));
        centres.create(new CentreInput(code, name, address, city, state, pin, "Centre Superintendent", "9810000" + String.format("%03d",
                centreRepo.count() + 1), code.toLowerCase() + "@centres.noep.test", labs));
    }

    private void approveAll() {
        centreRepo.findAll().forEach(c -> centres.decide(c.getId(), "approve", "Site inspection completed"));
    }

    /** Synthetic candidates (no real identity data) who have submitted GATE-27 with three city preferences each. */
    private void sampleApplications() {
        var gate = exams.findByCode("GATE-27").orElse(null);
        if (gate == null) return;
        List<ExamCity> cities = gate.getCities();
        String[][] prefs = {{"Delhi", "Kanpur", "Roorkee"}, {"Mumbai", "Pune", "Delhi"}, {"Mumbai", "Pune", "Hyderabad"},
                {"Bengaluru", "Chennai", "Hyderabad"}, {"Delhi", "Roorkee", "Kanpur"}, {"Patna", "Kolkata", "Bhubaneswar"},
                {"Hyderabad", "Bengaluru", "Chennai"}, {"Mumbai", "Delhi", "Pune"}, {"Guwahati", "Kolkata", "Patna"},
                {"Kanpur", "Delhi", "Roorkee"}, {"Chennai", "Bengaluru", "Hyderabad"}, {"Pune", "Mumbai", "Bengaluru"}};
        String[] names = {"Aarav Sharma", "Diya Patil", "Kabir Mehta", "Meera Nair", "Rohan Gupta", "Saanvi Kumari", "Arjun Reddy",
                "Ishita Desai", "Neel Baruah", "Priya Verma", "Karthik Subramanian", "Tanvi Kulkarni"};
        Instant base = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.DAYS);
        for (int i = 0; i < Math.min(sampleCandidates, names.length); i++) {
            Instant now = base.plus(i * 7L, ChronoUnit.MINUTES);
            CandidateProfile c = new CandidateProfile();
            c.setNeid(neids.next());
            c.setFullName(names[i]);
            c.setDateOfBirth(LocalDate.of(2002, 1 + i % 12, 5 + i));
            c.setGender(i % 2 == 0 ? "M" : "F");
            c.setCategory(Category.GEN);
            c.setEmail("gate.candidate" + (i + 1) + "@noep.test");
            c.setMobile("90000" + String.format("%05d", 10 + i));
            c.setIdentityHash(Hashing.sha256Hex("synthetic-allocation-candidate-" + i));
            c.setMaskedIdentityRef("XXXX-XXXX-" + String.format("%04d", 7100 + i));
            c.setIdentityVerified(true);
            c.setProfileSource("SEED");
            c.setStatus("ACTIVE");
            c.setCreatedAt(now);
            c.setUpdatedAt(now);
            candidates.save(c);

            ExamApplication a = new ExamApplication();
            a.setCandidateId(c.getId());
            a.setExamId(gate.getId());
            a.setDedupeKey(c.getId() + ":" + gate.getId());
            a.setStatus(ApplicationStatus.SUBMITTED);
            a.setEligibilityStatus("ELIGIBLE");
            a.setDeclaredQualification(QualificationLevel.GRADUATION);
            a.setExamLanguage("English");
            a.setPaymentStatus(PaymentStatus.PAID);
            a.setPreferencesSaved(true);
            a.setCreatedAt(now);
            a.setUpdatedAt(now);
            a.setSubmittedAt(now);
            a.setDocumentsFetchedAt(now);
            a.setApplicationNumber(sequences.nextApplicationNumber("GATE-27"));
            int rank = 1;
            for (String city : prefs[i]) {
                ExamCity ec = cities.stream().filter(x -> x.getCityName().equalsIgnoreCase(city)).findFirst().orElse(null);
                if (ec == null) continue;
                CityPreference p = new CityPreference();
                p.setApplication(a);
                p.setExamCityId(ec.getId());
                p.setPriority(rank++);
                a.getCityPreferences().add(p);
            }
            ApplicationPaper paper = new ApplicationPaper();
            paper.setApplication(a);
            paper.setPaperCode(i % 3 == 0 ? "ME" : "CS");
            paper.setPriority(1);
            a.getPapers().add(paper);
            applications.save(a);
        }
        log.info("Seeded {} synthetic GATE-27 applications for centre allocation (password not set; view via admin)", Math.min(sampleCandidates, names.length));
    }
}
