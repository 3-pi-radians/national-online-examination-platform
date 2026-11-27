package org.noep.seed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.security.AuthPrincipal;
import org.noep.sa1.admin.AdminPrincipalResolver;
import org.noep.sa1.admin.AdminUserRepository;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExaminationRepository;
import org.noep.sa1.examconfig.api.ExamCatalogApi;
import org.noep.sa1.examconfig.web.ExamDtos.*;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.workflow.*;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

/**
 * Synthetic SA2 demo data (development only): subjects, exam shifts in SA1, examination staff in every
 * onboarding state, a question bank covering every question type, translations, blueprints, and papers at
 * different lifecycle stages up to an encrypted paper awaiting custodian approval. Everything is created through
 * the real SA2 workflow services acting as the respective staff member, so every rule and audit applies.
 * Idempotent: skipped when SA2 subjects already exist.
 */
@Slf4j
@Component
@Order(20)
@RequiredArgsConstructor
@ConditionalOnProperty(name = {"noep.seed.enabled", "noep.mock.enabled"}, havingValue = "true")
public class VaultDemoSeeder implements ApplicationRunner {

    public static final String STAFF_PASSWORD = "Staff@12345";
    public static final String MOCK_EXAM = "MOCK-26";

    private final SubjectRepository subjects;
    private final StaffRepository staffRepository;
    private final StaffDocumentRepository documents;
    private final StaffDecisionRepository decisions;
    private final StaffPrincipalResolver staffResolver;
    private final AdminPrincipalResolver adminResolver;
    private final AdminUserRepository admins;
    private final ExamConfigService sa1ExamConfig;
    private final ExaminationRepository sa1Exams;
    private final ExamCatalogApi sa1Catalog;
    private final ExamReferenceService examRefs;
    private final StaffOnboardingService onboarding;
    private final QuestionService questions;
    private final ModerationService moderation;
    private final TranslationService translations;
    private final BlueprintService blueprints;
    private final PaperService papers;
    private final VaultService vault;
    private final ReleaseService releases;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;

    private final Map<String, Staff> staff = new HashMap<>();

    @Override
    public void run(ApplicationArguments args) {
        if (subjects.count() > 0) {
            log.info("SA2 demo data already present - seeding skipped");
            return;
        }
        log.info("Seeding SA2 paper-vault demo data ...");
        try {
            seed();
        } finally {
            SecurityContextHolder.clearContext();
        }
        log.info("SA2 demo data loaded: {} staff, password {}", staff.size(), STAFF_PASSWORD);
    }

    private void seed() {
        for (String[] s : new String[][]{{"GA", "General Aptitude"}, {"CS", "Computer Science and IT"}, {"MATH", "Mathematics"},
                {"PHY", "Physics"}, {"CHEM", "Chemistry"}, {"BIO", "Biology"}, {"ENG", "English Language"},
                {"REASON", "Reasoning"}, {"QUANT", "Quantitative Aptitude"}, {"GK", "General Awareness"}}) {
            Subject x = new Subject();
            x.setCode(s[0]);
            x.setName(s[1]);
            subjects.save(x);
        }
        seedSa1ShiftsAndMockExam();
        sa1Catalog.exportAll().forEach(e -> examRefs.syncAsSystem(e.examCode()));

        // ---------------- staff in every onboarding state
        staffMember("setter.cs", "Dr. Meera Krishnan", StaffRole.QUESTION_SETTER, "CS,GA", "English,Malayalam", StaffStatus.APPROVED,
                List.of("QUESTION_SETTER"), List.of("CS", "GA"), List.of());
        staffMember("setter.phy", "Prof. Arjun Bhat", StaffRole.QUESTION_SETTER, "PHY,MATH", "English,Kannada", StaffStatus.APPROVED,
                List.of("QUESTION_SETTER"), List.of("PHY", "MATH"), List.of());
        staffMember("moderator", "Dr. Kavita Rao", StaffRole.MODERATOR, "CS,GA,MATH,PHY", "English,Hindi,Telugu", StaffStatus.APPROVED,
                List.of("MODERATOR"), List.of("CS", "GA", "MATH", "PHY"), List.of());
        staffMember("translator", "Ravi Shankar", StaffRole.TRANSLATOR, "CS,GA", "English,Hindi,Tamil", StaffStatus.APPROVED,
                List.of("TRANSLATOR"), List.of("CS", "GA"), List.of());
        staffMember("reviewer", "Prof. Sundar Iyer", StaffRole.PAPER_REVIEWER, "CS", "English,Tamil", StaffStatus.APPROVED,
                List.of("PAPER_REVIEWER"), List.of(), List.of("GATE", "NTA"));
        staffMember("examadmin.gate", "Neha Gupta", StaffRole.PAPER_REVIEWER, "CS", "English,Hindi", StaffStatus.APPROVED,
                List.of("EXAM_BODY_ADMIN"), List.of(), List.of("GATE", "NTA"));
        staffMember("examadmin.ssc", "Vikas Jain", StaffRole.PAPER_REVIEWER, "REASON", "English,Hindi", StaffStatus.APPROVED,
                List.of("EXAM_BODY_ADMIN"), List.of(), List.of("SSC", "IBPS"));
        staffMember("custodian1", "Col. Rajveer Singh", StaffRole.KEY_CUSTODIAN, "GA", "English,Hindi,Punjabi", StaffStatus.APPROVED,
                List.of("KEY_CUSTODIAN"), List.of(), List.of("GATE", "NTA"));
        staffMember("custodian2", "Dr. Ananya Das", StaffRole.KEY_CUSTODIAN, "GA", "English,Bengali", StaffStatus.APPROVED,
                List.of("KEY_CUSTODIAN"), List.of(), List.of("GATE", "NTA"));
        staffMember("custodian3", "Ms. Priya Menon", StaffRole.KEY_CUSTODIAN, "GA", "English,Malayalam", StaffStatus.APPROVED,
                List.of("KEY_CUSTODIAN"), List.of(), List.of("GATE", "NTA"));
        staffMember("applicant.chem", "Anil Kumar", StaffRole.QUESTION_SETTER, "CHEM", "English,Hindi", StaffStatus.APPLIED,
                List.of(), List.of(), List.of());
        staffMember("applicant.mod", "Sunita Paul", StaffRole.MODERATOR, "BIO,CHEM", "English,Bengali", StaffStatus.UNDER_REVIEW,
                List.of(), List.of(), List.of());
        staffMember("rejected", "Rahul Mehta", StaffRole.TRANSLATOR, "ENG", "English,Gujarati", StaffStatus.REJECTED,
                List.of(), List.of(), List.of());
        staffMember("suspended", "Deepak Verma", StaffRole.QUESTION_SETTER, "QUANT", "English,Hindi", StaffStatus.SUSPENDED,
                List.of("QUESTION_SETTER"), List.of("QUANT"), List.of());

        // ---------------- question bank (all types), moderation and translations
        for (JsonNode q : readQuestions()) seedQuestion(q);

        // ---------------- blueprints
        BlueprintService.BlueprintView gateBp = as("examadmin.gate", () -> blueprints.create(new BlueprintService.SaveRequest(
                "GATE 2027 – CS paper pattern", "GATE-27", "CS", false, json(GATE_CS_SPEC))));
        as("examadmin.gate", () -> blueprints.create(new BlueprintService.SaveRequest(
                "Objective three-section template", null, null, true, json(TEMPLATE_SPEC))));
        as("examadmin.gate", () -> blueprints.create(new BlueprintService.SaveRequest(
                "JEE Main 2027 – Paper 1 (draft, invalid)", "JEE-MAIN-27", "P1", false, json(INVALID_JEE_SPEC))));
        BlueprintService.BlueprintView mockBp = as("examadmin.gate", () -> blueprints.create(new BlueprintService.SaveRequest(
                "National mock test – aptitude", MOCK_EXAM, MOCK_EXAM, false, json(MOCK_SPEC))));
        Long gateBpv = gateBp.versions().get(0).id();

        // ---------------- papers at different stages
        // 1) GATE CS main paper: approved, frozen, encrypted, scheduled; 1 of 2 custodian approvals recorded
        PaperService.PaperDetail main = as("examadmin.gate", () -> papers.autoAssemble(new PaperService.AutoRequest(gateBpv,
                "GATE 2027 – CS – main paper", 42L)));
        Long mainV = main.versions().get(0).id();
        approveFreezeSeal(mainV);
        ReleaseService.CeremonyView gateCeremony = as("examadmin.gate", () -> releases.schedule(new ReleaseService.ScheduleRequest(mainV,
                List.of(id("custodian1"), id("custodian2"), id("custodian3")), 2, Instant.parse("2027-02-06T02:30:00Z"), null, null)));
        as("examadmin.gate", () -> releases.dispatch(gateCeremony.id()));
        as("custodian1", () -> releases.decide(gateCeremony.id(), new ReleaseService.DecisionRequest("APPROVE", "Verified schedule and centres")));

        // 2) GATE CS reserve paper: submitted, waiting for a reviewer
        PaperService.PaperDetail reserve = as("examadmin.gate", () -> papers.autoAssemble(new PaperService.AutoRequest(gateBpv,
                "GATE 2027 – CS – reserve paper", 7L)));
        as("examadmin.gate", () -> papers.submit(reserve.versions().get(0).id()));

        // 3) GATE DA: manual draft with two questions
        PaperService.PaperDetail da = as("examadmin.gate", () -> papers.createManual(new PaperService.CreateManualRequest("GATE-27", "DA",
                "GATE 2027 – DA – manual draft", 180, "Answer all questions.", 1,
                List.of(new PaperService.SectionInput("A", "General Aptitude", "1 mark each", null)))));
        Long daV = da.versions().get(0).id();
        List<QuestionService.QuestionSummary> ga = as("examadmin.gate", () -> questions.list("approved", "GA", null, null, null, null, 0, 10).items());
        for (QuestionService.QuestionSummary g : ga.subList(0, Math.min(2, ga.size()))) {
            Long versionId = as("examadmin.gate", () -> questions.get(g.id())).versions().stream()
                    .filter(v -> v.status().equals("APPROVED")).findFirst().orElseThrow().id();
            as("examadmin.gate", () -> papers.addQuestion(daV, new PaperService.ItemRequest("A", "A", versionId, null, null)));
        }

        // 4) National mock test: full lifecycle; two custodians approved, released automatically at its time
        PaperService.PaperDetail mock = as("examadmin.gate", () -> papers.autoAssemble(new PaperService.AutoRequest(mockBp.versions().get(0).id(),
                "National mock test – aptitude", 3L)));
        Long mockV = mock.versions().get(0).id();
        approveFreezeSeal(mockV);
        Instant shiftStart = mockShiftStart();
        ReleaseService.CeremonyView mockCeremony = as("examadmin.gate", () -> releases.schedule(new ReleaseService.ScheduleRequest(mockV,
                List.of(id("custodian1"), id("custodian2"), id("custodian3")), 2, shiftStart.minus(Duration.ofMinutes(2)), null, null)));
        as("examadmin.gate", () -> releases.dispatch(mockCeremony.id()));
        as("custodian2", () -> releases.decide(mockCeremony.id(), new ReleaseService.DecisionRequest("APPROVE", null)));
        as("custodian3", () -> releases.decide(mockCeremony.id(), new ReleaseService.DecisionRequest("APPROVE", null)));
    }

    private void approveFreezeSeal(Long versionId) {
        as("examadmin.gate", () -> papers.submit(versionId));
        as("reviewer", () -> papers.claimReview(versionId));
        as("reviewer", () -> papers.review(versionId, new PaperService.ReviewRequest("APPROVE", "Blueprint constraints verified; answer keys checked.")));
        as("examadmin.gate", () -> papers.freeze(versionId));
        as("examadmin.gate", () -> vault.seal(versionId));
    }

    // ------------------------------------------------------------------ SA1 data needed by SA2

    private void seedSa1ShiftsAndMockExam() {
        Map<String, List<ShiftDto>> shifts = new LinkedHashMap<>();
        shifts.put("GATE-27", List.of(shift("S1", "Session 1", "2027-02-06T04:00:00Z", 180), shift("S2", "Session 2", "2027-02-06T09:00:00Z", 180)));
        shifts.put("JEE-MAIN-27", List.of(shift("S1", "Paper 1 – Shift 1", "2027-01-22T03:30:00Z", 180), shift("S2", "Paper 1 – Shift 2", "2027-01-22T09:30:00Z", 180)));
        shifts.put("CUET-UG-27", List.of(shift("S1", "Slot 1", "2027-05-15T03:30:00Z", 120)));
        shifts.put("SSC-CGL-27", List.of(shift("T1", "Tier I", "2027-02-20T04:30:00Z", 60)));
        shifts.put("IBPS-PO-27", List.of(shift("PRE", "Preliminary", "2027-01-10T04:30:00Z", 60)));
        shifts.forEach((code, list) -> {
            boolean none = sa1Catalog.export(code).map(e -> e.shifts().isEmpty()).orElse(false);
            if (none) sa1Exams.findByCode(code).ifPresent(e -> sa1ExamConfig.configureShifts(e.getId(), new ShiftConfigRequest(list)));
        });
        if (sa1Exams.findByCode(MOCK_EXAM).isEmpty()) {
            Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
            ExamView v = sa1ExamConfig.create(new ExamUpsertRequest(MOCK_EXAM, "NTA", "MOCK", "National Mock Test 2026 (paper-vault demo)",
                    "Short mock test used to demonstrate the full paper-vault lifecycle, including scheduled release.",
                    "Open to everyone.", "CLASS_10", "Not open for candidate applications.",
                    now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)), 0, false, List.of("English", "Hindi"),
                    List.of(new CityDto(null, "Delhi", "Delhi", true), new CityDto(null, "Chennai", "Tamil Nadu", true)), List.of(), List.of()));
            sa1ExamConfig.configureShifts(v.id(), new ShiftConfigRequest(List.of(
                    new ShiftDto("M1", "Mock", now.plus(Duration.ofMinutes(12)), 15, true))));
        }
    }

    private Instant mockShiftStart() {
        return sa1Catalog.export(MOCK_EXAM).orElseThrow().shifts().get(0).startsAt();
    }

    private static ShiftDto shift(String code, String stage, String startsAt, int minutes) {
        return new ShiftDto(code, stage, Instant.parse(startsAt), minutes, true);
    }

    // ------------------------------------------------------------------ staff

    private void staffMember(String key, String name, StaffRole requested, String expertise, String languages, StaffStatus target,
                             List<String> roles, List<String> subjectScopes, List<String> bodies) {
        Instant now = Instant.now();
        Staff s = new Staff();
        s.setStaffCode(org.noep.common.util.Refs.prefixed("STF", 8));
        s.setFullName(name);
        s.setEmail(key + "@noep.test");
        s.setPhone("98" + String.format("%08d", Math.abs(key.hashCode()) % 100_000_000));
        s.setPasswordHash(encoder.encode(STAFF_PASSWORD));
        s.setStatus(StaffStatus.APPLIED);
        s.setRequestedRole(requested);
        s.setQualifications("Ph.D. / M.Tech in the subject; 10+ years of teaching (synthetic profile)");
        s.setExperienceYears(12);
        s.setExperience("Synthetic demo profile – not a real person.");
        s.setExpertise(expertise);
        s.setSpecialisation(expertise.replace(",", ", "));
        s.setLanguages(languages);
        s.setCertifications("NOEP confidentiality undertaking (demo)");
        s.setInstitution("Demo Institute of Technology");
        s.setAppliedAt(now);
        s.setUpdatedAt(now);
        s = staffRepository.save(s);
        byte[] pdf = ("%PDF-1.4\n% synthetic degree certificate for " + name + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
        StaffDocument d = new StaffDocument();
        d.setStaffId(s.getId());
        d.setDocType("DEGREE");
        d.setFileName("degree-certificate.pdf");
        d.setContentType("application/pdf");
        d.setSizeBytes(pdf.length);
        d.setSha256(org.noep.common.util.Hashing.sha256Hex(new String(pdf, StandardCharsets.US_ASCII)));
        d.setContent(pdf);
        d.setVerificationStatus("VERIFIED_SIMULATED");
        d.setVerificationRef("DV-SEED");
        d.setUploadedAt(now);
        documents.save(d);
        StaffDecision dec = new StaffDecision();
        dec.setStaffId(s.getId());
        dec.setAction("APPLIED");
        dec.setToStatus("APPLIED");
        dec.setRemarks("Applied for " + requested);
        dec.setActor(s.getStaffCode());
        dec.setDecidedAt(now);
        decisions.save(dec);
        Long id = s.getId();
        if (target != StaffStatus.APPLIED) {
            asAdmin(() -> onboarding.startReview(id, "Documents received"));
        }
        if (target == StaffStatus.APPROVED || target == StaffStatus.SUSPENDED) {
            asAdmin(() -> onboarding.approve(id, new StaffOnboardingService.AccessRequest(roles, subjectScopes, bodies, "Credentials verified")));
        }
        if (target == StaffStatus.REJECTED) asAdmin(() -> onboarding.reject(id, "Required language proficiency not demonstrated"));
        if (target == StaffStatus.SUSPENDED) asAdmin(() -> onboarding.suspend(id, "Conflict of interest under investigation"));
        staff.put(key, staffRepository.findById(id).orElseThrow());
    }

    private Long id(String key) {
        return staff.get(key).getId();
    }

    // ------------------------------------------------------------------ questions

    private void seedQuestion(JsonNode q) {
        String author = q.get("author").asText();
        String status = q.get("status").asText();
        QuestionService.VersionInput in = new QuestionService.VersionInput(q.get("type").asText(), q.get("difficulty").asText(),
                q.get("marks").decimalValue(), q.path("neg").decimalValue(), "English", q.get("topic").asText(), 120,
                q.hasNonNull("evaluation") ? q.get("evaluation").asText() : null, q.get("body"));
        QuestionService.QuestionDetail d = as(author, () -> questions.create(new QuestionService.CreateRequest(q.get("subject").asText(),
                q.get("topic").asText(), q.hasNonNull("subtopic") ? q.get("subtopic").asText() : null, in)));
        Long qid = d.summary().id();
        if (status.equals("DRAFT")) return;
        as(author, () -> questions.submit(qid));
        if (status.equals("SUBMITTED")) return;
        Long versionId = d.versions().get(0).id();
        as("moderator", () -> moderation.claim(versionId));
        if (status.equals("REJECTED")) {
            as("moderator", () -> moderation.decide(versionId, new ModerationService.DecisionRequest("REQUEST_CHANGES",
                    q.path("rejectComment").asText("Please revise"), List.of("options"))));
            return;
        }
        as("moderator", () -> moderation.decide(versionId, new ModerationService.DecisionRequest("APPROVE", "Content, key and marks verified",
                List.of("content", "answer-key", "difficulty", "marks"))));
        if (q.path("translateHindi").asBoolean(false)) {
            QuestionService.TranslationView t = as("translator", () -> translations.save(versionId, "Hindi", q.get("hindi")));
            as("translator", () -> translations.submit(t.id()));
            as("moderator", () -> translations.review(t.id(), new TranslationService.ReviewRequest("APPROVE", "Accurate")));
        }
    }

    private List<JsonNode> readQuestions() {
        try (InputStream in = new ClassPathResource("seed/sa2-questions.json").getInputStream()) {
            List<JsonNode> out = new ArrayList<>();
            mapper.readTree(in).get("questions").forEach(out::add);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read SA2 seed questions", e);
        }
    }

    // ------------------------------------------------------------------ acting as someone

    private <T> T as(String staffKey, Supplier<T> action) {
        AuthPrincipal p = staffResolver.resolve(id(staffKey)).orElseThrow();
        return run(p, action);
    }

    private <T> T asAdmin(Supplier<T> action) {
        AuthPrincipal p = adminResolver.resolve(admins.findByUsername("admin").orElseThrow().getId()).orElseThrow();
        return run(p, action);
    }

    private static <T> T run(AuthPrincipal p, Supplier<T> action) {
        var auth = new UsernamePasswordAuthenticationToken(p, null, p.authorities().stream().map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private JsonNode json(String s) {
        try {
            return mapper.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ blueprint specifications

    static final String GATE_CS_SPEC = """
            {"instructions": "Answer all questions in sections A to C and any two questions in section D. MCQs carry negative marks; MSQ and NAT do not.",
             "durationMinutes": 180, "totalMarks": 24, "sets": 2, "allowRepeatAcrossSets": false,
             "sections": [
               {"code": "A", "title": "General Aptitude", "instructions": "1 mark each, 1/3 negative", "subjectCode": "GA",
                "questionTypes": ["SINGLE_CORRECT"], "count": 2, "marksPerQuestion": 1, "negativeMarks": 0.33, "difficulty": {"EASY": 1, "MEDIUM": 1}},
               {"code": "B", "title": "Core CS – MCQ / MSQ", "instructions": "2 marks each", "subjectCode": "CS",
                "questionTypes": ["SINGLE_CORRECT", "MULTIPLE_CORRECT"], "count": 4, "marksPerQuestion": 2, "negativeMarks": 0,
                "difficulty": {"EASY": 1, "MEDIUM": 2, "HARD": 1}, "topics": {"Algorithms": 1}},
               {"code": "C", "title": "Core CS – numerical answer", "instructions": "Enter a number", "subjectCode": "CS",
                "questionTypes": ["NUMERICAL"], "count": 2, "marksPerQuestion": 2, "negativeMarks": 0},
               {"code": "D", "title": "Descriptive", "instructions": "Attempt any two of three", "subjectCode": "CS",
                "questionTypes": ["SHORT_ANSWER", "LONG_ANSWER"], "count": 3, "attempt": 2, "marksPerQuestion": 5, "negativeMarks": 0}
             ]}""";

    static final String TEMPLATE_SPEC = """
            {"instructions": "Template: aptitude, core objective, numerical.", "durationMinutes": 120, "totalMarks": 30, "sets": 3,
             "allowRepeatAcrossSets": false,
             "sections": [
               {"code": "A", "title": "Aptitude", "subjectCode": "GA", "questionTypes": ["SINGLE_CORRECT"], "count": 10, "marksPerQuestion": 1, "negativeMarks": 0.25},
               {"code": "B", "title": "Core objective", "subjectCode": "CS", "questionTypes": ["SINGLE_CORRECT", "MULTIPLE_CORRECT"], "count": 5, "marksPerQuestion": 2, "negativeMarks": 0},
               {"code": "C", "title": "Numerical", "subjectCode": "CS", "questionTypes": ["NUMERICAL"], "count": 5, "marksPerQuestion": 2, "negativeMarks": 0}
             ]}""";

    static final String INVALID_JEE_SPEC = """
            {"durationMinutes": 180, "totalMarks": 300, "sets": 2, "allowRepeatAcrossSets": false,
             "sections": [
               {"code": "M", "title": "Mathematics", "subjectCode": "MATH", "questionTypes": ["SINGLE_CORRECT"], "count": 20, "marksPerQuestion": 4, "negativeMarks": 1,
                "difficulty": {"EASY": 5, "MEDIUM": 5, "HARD": 5}, "topics": {"Calculus": 15, "Algebra": 10}},
               {"code": "P", "title": "Physics", "subjectCode": "PHY", "questionTypes": ["SHORT_ANSWER"], "count": 5, "marksPerQuestion": 4, "negativeMarks": 1}
             ]}""";

    static final String MOCK_SPEC = """
            {"instructions": "Mock test – aptitude only.", "durationMinutes": 15, "totalMarks": 3, "sets": 1, "allowRepeatAcrossSets": false,
             "sections": [
               {"code": "A", "title": "Aptitude", "instructions": "1 mark each", "subjectCode": "GA", "questionTypes": ["SINGLE_CORRECT"],
                "count": 3, "marksPerQuestion": 1, "negativeMarks": 0}
             ]}""";
}
