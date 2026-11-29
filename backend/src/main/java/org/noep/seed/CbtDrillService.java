package org.noep.seed;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.error.ApiException;
import org.noep.common.security.AuthPrincipal;
import org.noep.sa1.allocation.AllocationService;
import org.noep.sa1.application.*;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExaminationRepository;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa1.examconfig.web.ExamDtos.*;
import org.noep.sa2.vault.data.StaffRepository;
import org.noep.sa2.vault.workflow.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * DEVELOPMENT ONLY. Sets up a short practice examination that starts in a few minutes, through the real modules:
 * SA1 exam + shift + submitted applications + centre allocation and admit cards; SA2 blueprint → paper → review →
 * freeze → encrypt → key ceremony (2 of 3 custodians) → bundles dispatched to SA3, released automatically at
 * its time. Lets the CBT flow be demonstrated at any time without waiting for a real exam date.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.mock.enabled", havingValue = "true")
public class CbtDrillService {

    static final String SPEC = """
            {"instructions": "Practice drill covering every question type. Single-correct questions carry negative marks.",
             "durationMinutes": 20, "totalMarks": 17, "sets": 1, "allowRepeatAcrossSets": false,
             "sections": [
               {"code": "A", "title": "General Aptitude", "instructions": "1 mark each, 1/3 negative", "subjectCode": "GA",
                "questionTypes": ["SINGLE_CORRECT"], "count": 2, "marksPerQuestion": 1, "negativeMarks": 0.33},
               {"code": "B", "title": "Computer Science – MSQ and numerical", "instructions": "2 marks each, no negative marking", "subjectCode": "CS",
                "questionTypes": ["MULTIPLE_CORRECT", "NUMERICAL"], "count": 2, "marksPerQuestion": 2, "negativeMarks": 0},
               {"code": "C", "title": "Mathematics – fill in and matching", "instructions": "2 marks each", "subjectCode": "MATH",
                "questionTypes": ["FILL_BLANK", "MATCHING"], "count": 2, "marksPerQuestion": 2, "negativeMarks": 0},
               {"code": "D", "title": "Physics – true/false and assertion–reason", "instructions": "1 mark each", "subjectCode": "PHY",
                "questionTypes": ["TRUE_FALSE", "ASSERTION_REASON"], "count": 2, "marksPerQuestion": 1, "negativeMarks": 0},
               {"code": "E", "title": "Descriptive", "instructions": "Answer in your own words", "subjectCode": "CS",
                "questionTypes": ["SHORT_ANSWER"], "count": 1, "marksPerQuestion": 5, "negativeMarks": 0}
             ]}""";

    static final List<String> CANDIDATES = List.of("ananya.iyer@noep.test", "vikram.rao@noep.test");

    private final ExamConfigService sa1Exams;
    private final ExaminationRepository examinations;
    private final CandidateRepository candidates;
    private final ExamApplicationRepository applications;
    private final NumberSequences sequences;
    private final AllocationService allocation;
    private final ExamReferenceService examRefs;
    private final BlueprintService blueprints;
    private final PaperService papers;
    private final VaultService vault;
    private final ReleaseService releases;
    private final AnswerKeyExportService exports;
    private final StaffRepository staff;
    private final StaffPrincipalResolver staffResolver;
    private final ObjectMapper mapper;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public synchronized Map<String, Object> createDrill(int startsInMinutes, int durationMinutes) {
        if (startsInMinutes < 3 || startsInMinutes > 60) throw ApiException.badRequest("INVALID_DRILL", "Start the drill in 3–60 minutes");
        if (durationMinutes < 15 || durationMinutes > 120) throw ApiException.badRequest("INVALID_DRILL", "Drill duration must be 15–120 minutes (papers are at least 15 minutes long)");
        Instant start = Instant.now().plus(Duration.ofMinutes(startsInMinutes)).truncatedTo(ChronoUnit.MINUTES).plus(Duration.ofMinutes(1));
        return createAt(start, durationMinutes, start.minus(Duration.ofMinutes(1)));
    }

    /** Builds a drill for an exact start and key-release time (also used by automated tests). */
    public synchronized Map<String, Object> createAt(Instant start, int durationMinutes, Instant keyRelease) {
        SecurityContext outer = SecurityContextHolder.getContext();
        try {
            return build(start, durationMinutes, keyRelease);
        } finally {
            SecurityContextHolder.setContext(outer);
        }
    }

    private Map<String, Object> build(Instant start, int duration, Instant keyRelease) {
        Instant now = Instant.now();
        String base = "DRILL-" + DateTimeFormatter.ofPattern("MMddHHmmss").withZone(ZoneId.of("Asia/Kolkata")).format(start);
        String code = uniqueCode(base);

        // ---------------- SA1: exam, shift, submitted applications, allocation + admit cards
        ExamView v = sa1Exams.create(new ExamUpsertRequest(code, "NTA", "DRILL", "Practice drill " + code,
                "Short practice examination used to demonstrate computer-based delivery.", "Demo candidates only.", "CLASS_10",
                "Practice drill.", now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)), 0, false, List.of("English"),
                List.of(new CityDto(null, "Delhi", "Delhi", true)), List.of(), List.of()));
        sa1Exams.configureShifts(v.id(), new ShiftConfigRequest(List.of(new ShiftDto("D1", "Drill", start, duration, true))));
        Long delhiCityId = jdbc.queryForObject("select id from exam_city where exam_id = ?", Long.class, v.id());
        int n = 0;
        for (String email : CANDIDATES) {
            CandidateProfile c = candidates.findByEmail(email).orElse(null);
            if (c == null) continue;
            ExamApplication a = new ExamApplication();
            a.setCandidateId(c.getId());
            a.setExamId(v.id());
            a.setDedupeKey(c.getId() + ":" + v.id());
            a.setStatus(ApplicationStatus.SUBMITTED);
            a.setEligibilityStatus("ELIGIBLE");
            a.setDeclaredQualification(QualificationLevel.GRADUATION);
            a.setExamLanguage("English");
            a.setPaymentStatus(PaymentStatus.WAIVED);
            a.setPreferencesSaved(true);
            a.setCreatedAt(now);
            a.setUpdatedAt(now);
            a.setSubmittedAt(now.plusMillis(n));
            a.setApplicationNumber(sequences.nextApplicationNumber(code));
            CityPreference p = new CityPreference();
            p.setApplication(a);
            p.setExamCityId(delhiCityId);
            p.setPriority(1);
            a.getCityPreferences().add(p);
            applications.save(a);
            n++;
        }
        if (n == 0) throw ApiException.unprocessable("NO_DEMO_CANDIDATES", "The demo candidates are missing");
        AllocationService.RunView preview = allocation.preview(v.id(), true);
        AllocationService.RunView confirmed = allocation.confirm(preview.runRef());

        // ---------------- SA2: paper through the vault, ceremony, distribution to SA3
        examRefs.syncAsSystem(code);
        BlueprintService.BlueprintView bp = as("examadmin.gate", () -> blueprints.create(new BlueprintService.SaveRequest(
                "Practice drill " + code, code, code, false, json(SPEC.replace("\"durationMinutes\": 20", "\"durationMinutes\": " + Math.max(15, duration))))));
        PaperService.PaperDetail paper = as("examadmin.gate", () -> papers.autoAssemble(new PaperService.AutoRequest(bp.versions().get(0).id(),
                "Practice drill " + code, now.toEpochMilli() % 1000)));
        Long pv = paper.versions().get(0).id();
        as("examadmin.gate", () -> papers.submit(pv));
        as("reviewer", () -> papers.claimReview(pv));
        as("reviewer", () -> papers.review(pv, new PaperService.ReviewRequest("APPROVE", "Practice drill")));
        as("examadmin.gate", () -> papers.freeze(pv));
        as("examadmin.gate", () -> vault.seal(pv));
        ReleaseService.CeremonyView ceremony = as("examadmin.gate", () -> releases.schedule(new ReleaseService.ScheduleRequest(pv,
                List.of(id("custodian1"), id("custodian2"), id("custodian3")), 2, keyRelease, null, null)));
        as("examadmin.gate", () -> releases.dispatch(ceremony.id()));
        as("custodian1", () -> releases.decide(ceremony.id(), new ReleaseService.DecisionRequest("APPROVE", "Practice drill")));
        as("custodian2", () -> releases.decide(ceremony.id(), new ReleaseService.DecisionRequest("APPROVE", "Practice drill")));
        log.info("Practice drill {} created: starts {}, {} candidates, ceremony {}", code, start, n, ceremony.ceremonyRef());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("examCode", code);
        out.put("startsAt", start);
        out.put("durationMinutes", duration);
        out.put("keyReleaseAt", keyRelease);
        out.put("candidates", CANDIDATES.subList(0, n));
        out.put("allocated", confirmed.summary().get("allocated"));
        out.put("ceremonyRef", ceremony.ceremonyRef());
        out.put("examId", v.id());
        out.put("bundles", ceremony.bundles().size());
        return out;
    }

    /** Exports the drill's answer key from the paper vault to evaluation (SA4); only after the exam has ended. */
    public synchronized Map<String, Object> exportAnswerKey(String examCode) {
        SecurityContext outer = SecurityContextHolder.getContext();
        try {
            Long versionId = as("examadmin.gate", () -> papers.list(null, examCode, 0, 5).items().stream().findFirst()
                    .map(PaperService.PaperSummary::latestVersionId).orElseThrow(() -> ApiException.notFound("Paper for " + examCode)));
            AnswerKeyExportService.ExportView v = as("examadmin.gate", () -> exports.export(versionId));
            return Map.of("examCode", examCode, "exportRef", v.exportRef(), "status", v.status());
        } finally {
            SecurityContextHolder.setContext(outer);
        }
    }

    private String uniqueCode(String base) {
        String code = base;
        for (char c = 'A'; examinations.findByCode(code).isPresent(); c++) code = base + c;
        return code;
    }

    private Long id(String key) {
        return staff.findByEmail(key + "@noep.test").orElseThrow(() -> ApiException.unprocessable("DEMO_STAFF_MISSING", "Demo staff " + key + " missing")).getId();
    }

    private <T> T as(String staffKey, Supplier<T> action) {
        AuthPrincipal p = staffResolver.resolve(id(staffKey)).orElseThrow();
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities().stream().map(SimpleGrantedAuthority::new).toList()));
        SecurityContextHolder.setContext(ctx);
        return action.get();
    }

    private com.fasterxml.jackson.databind.JsonNode json(String s) {
        try {
            return mapper.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
