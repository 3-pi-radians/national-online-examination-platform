package org.noep.seed;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Hashing;
import org.noep.sa1.admin.AdminRoleRepository;
import org.noep.sa1.admin.AdminUser;
import org.noep.sa1.admin.AdminUserRepository;
import org.noep.sa1.application.*;
import org.noep.sa1.candidate.*;
import org.noep.sa1.registration.*;
import org.noep.sa1.examconfig.ExamBody;
import org.noep.sa1.examconfig.ExamBodyRepository;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.web.ExamDtos.*;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa4.gateway.mock.server.SyntheticIdentityRegistry;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Loads synthetic demonstration data (development only; disabled in the prod profile).
 * Idempotent: runs once on an empty database.
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
@ConditionalOnProperty(name = {"noep.seed.enabled", "noep.mock.enabled"}, havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    public static final String DEMO_PASSWORD = "Demo@12345";

    private final ExamBodyRepository bodies;
    private final ExamConfigService examConfig;
    private final AdminUserRepository admins;
    private final AdminRoleRepository roles;
    private final CandidateRepository candidates;
    private final CandidateAuthRepository candidateAuth;
    private final RegistrationSessionRepository registrationSessions;
    private final IdentityVerificationRepository verifications;
    private final ExamApplicationRepository applications;
    private final NumberSequences sequences;
    private final NeidGenerator neids;
    private final PasswordEncoder encoder;
    private final SyntheticIdentityRegistry registry;
    private final NoepProperties props;
    private final org.noep.sa1.examconfig.ExaminationRepository examinations;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (bodies.findByCode("NTA").isPresent()) {
            log.info("Base demo data already present - only adding missing examinations");
            seedEngineeringExams(Instant.now().truncatedTo(ChronoUnit.HOURS));
            return;
        }
        log.info("Seeding synthetic demo data ...");
        body("NTA", "National Testing Agency");
        body("SSC", "Staff Selection Commission");
        body("IBPS", "Institute of Banking Personnel Selection");
        body("STATE", "State Examination Board");

        Instant now = Instant.now().truncatedTo(ChronoUnit.HOURS);
        List<CityDto> metroCities = List.of(city("Delhi", "Delhi"), city("Mumbai", "Maharashtra"), city("Chennai", "Tamil Nadu"),
                city("Kolkata", "West Bengal"), city("Bengaluru", "Karnataka"), city("Hyderabad", "Telangana"),
                city("Lucknow", "Uttar Pradesh"), city("Jaipur", "Rajasthan"), city("Guwahati", "Assam"), city("Bhopal", "Madhya Pradesh"));

        // 1. CUET-UG: school leavers, no age limit, Class 12 marks, category fee slabs
        Long cuet = exam(new ExamUpsertRequest("CUET-UG-27", "NTA", "CUET-UG",
                "Common University Entrance Test (UG) 2027",
                "Single national entrance test for undergraduate admissions to participating central and state universities.",
                "Class 12 passed (2024 or later) with at least 50% (45% for SC/ST/PwD). No upper age limit.",
                "CLASS_12",
                "Computer-based test in 13 languages. Carry the admit card and an original photo ID. City preference is not a guarantee of allocation.",
                now.minus(Duration.ofDays(10)), now.plus(Duration.ofDays(40)), 100000, false,
                List.of("English", "Hindi", "Tamil", "Telugu", "Bengali", "Marathi", "Gujarati", "Kannada", "Malayalam", "Odia", "Punjabi", "Assamese", "Urdu"),
                metroCities,
                List.of(doc("CLASS_10_MARKSHEET", true), doc("CLASS_12_MARKSHEET", true), doc("CATEGORY_CERTIFICATE", false), doc("PWD_CERTIFICATE", false)),
                List.of(fee("OBC_FEE", "OBC-NCL concession", "CATEGORY", "OBC", "FIXED_FEE", 90000),
                        fee("EWS_FEE", "EWS concession", "CATEGORY", "EWS", "FIXED_FEE", 90000),
                        fee("SC_FEE", "SC concession", "CATEGORY", "SC", "FIXED_FEE", 80000),
                        fee("ST_FEE", "ST concession", "CATEGORY", "ST", "FIXED_FEE", 80000),
                        fee("PWD_FEE", "PwD concession", "PWD", "true", "FIXED_FEE", 80000))),
                """
                {"asOnDate":"2027-07-01","rules":[
                  {"type":"QUALIFICATION","minLevel":"CLASS_12"},
                  {"type":"MIN_PERCENTAGE","qualification":"CLASS_12","minPercent":50,"minPercentByCategory":{"SC":45,"ST":45,"PWD":45}},
                  {"type":"PASSING_YEAR","qualification":"CLASS_12","minYear":2024,"maxYear":2027},
                  {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
                  {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
                ]}""", true);

        // 2. SSC CGL: graduates, age 18-32 with relaxation, zero fee for women/SC/ST/PwD
        exam(new ExamUpsertRequest("SSC-CGL-27", "SSC", "SSC-CGL",
                "Combined Graduate Level Examination 2027",
                "Recruitment to Group B and C posts in central government ministries and departments.",
                "Graduate; age 18-32 on 01-01-2027 (relaxation: OBC +3, SC/ST +5, PwD +10). No fee for women, SC, ST and PwD candidates.",
                "GRADUATION",
                "Tier-I is a computer-based test. Fee exemption is applied automatically on the server.",
                now.minus(Duration.ofDays(5)), now.plus(Duration.ofDays(25)), 10000, false,
                List.of("English", "Hindi", "Tamil", "Telugu", "Bengali", "Marathi", "Kannada", "Malayalam"),
                metroCities.subList(0, 8),
                List.of(doc("CLASS_10_MARKSHEET", true), doc("GRADUATION_MARKSHEET", true), doc("CATEGORY_CERTIFICATE", false), doc("PWD_CERTIFICATE", false)),
                List.of(fee("WOMEN_EXEMPT", "Women candidates are exempt", "GENDER", "F", "WAIVE", 0),
                        fee("SC_EXEMPT", "SC candidates are exempt", "CATEGORY", "SC", "WAIVE", 0),
                        fee("ST_EXEMPT", "ST candidates are exempt", "CATEGORY", "ST", "WAIVE", 0),
                        fee("PWD_EXEMPT", "PwD candidates are exempt", "PWD", "true", "WAIVE", 0))),
                """
                {"asOnDate":"2027-01-01","rules":[
                  {"type":"AGE","minAge":18,"maxAge":32,"ageRelaxationYears":{"OBC":3,"SC":5,"ST":5,"PWD":10}},
                  {"type":"QUALIFICATION","minLevel":"GRADUATION"},
                  {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
                  {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
                ]}""", true);

        // 3. Bank PO: graduates with 60% (55% SC/ST/PwD), age 20-30, attempt limit, reduced fee
        Long[] pastBankExams = new Long[4];
        for (int i = 0; i < 4; i++) {
            int year = 2022 + i;
            pastBankExams[i] = exam(new ExamUpsertRequest("IBPS-PO-" + (year % 100), "IBPS", "BANK-PO",
                    "Probationary Officers Examination " + year + " (closed)",
                    "Past cycle, kept for attempt counting.", "Past cycle.", "GRADUATION", null,
                    Instant.parse(year + "-07-01T00:00:00Z"), Instant.parse(year + "-07-31T00:00:00Z"), 85000, false,
                    List.of("English", "Hindi"), List.of(city("Delhi", "Delhi")), List.of(doc("GRADUATION_MARKSHEET", true)), List.of()),
                    null, false);
        }
        exam(new ExamUpsertRequest("IBPS-PO-27", "IBPS", "BANK-PO",
                "Probationary Officers Examination 2027",
                "Recruitment of Probationary Officers / Management Trainees in participating public sector banks.",
                "Graduate with 60% (55% for SC/ST/PwD); age 20-30 on 01-11-2026 with relaxation; maximum 4 attempts for General/OBC/EWS.",
                "GRADUATION",
                "Preliminary and main examinations are computer based. Fee: Rs 850 (Rs 175 for SC/ST/PwD).",
                now.minus(Duration.ofDays(3)), now.plus(Duration.ofDays(20)), 85000, false,
                List.of("English", "Hindi"),
                metroCities.subList(0, 6),
                List.of(doc("CLASS_10_MARKSHEET", true), doc("CLASS_12_MARKSHEET", true), doc("GRADUATION_MARKSHEET", true),
                        doc("CATEGORY_CERTIFICATE", false), doc("PWD_CERTIFICATE", false)),
                List.of(fee("SC_FEE", "SC intimation charges only", "CATEGORY", "SC", "FIXED_FEE", 17500),
                        fee("ST_FEE", "ST intimation charges only", "CATEGORY", "ST", "FIXED_FEE", 17500),
                        fee("PWD_FEE", "PwD intimation charges only", "PWD", "true", "FIXED_FEE", 17500))),
                """
                {"asOnDate":"2026-11-01","rules":[
                  {"type":"AGE","minAge":20,"maxAge":30,"ageRelaxationYears":{"OBC":3,"SC":5,"ST":5,"PWD":10}},
                  {"type":"QUALIFICATION","minLevel":"GRADUATION"},
                  {"type":"MIN_PERCENTAGE","qualification":"GRADUATION","minPercent":60,"minPercentByCategory":{"SC":55,"ST":55,"PWD":55}},
                  {"type":"ATTEMPT_LIMIT","series":"BANK-PO","maxAttempts":4,"maxAttemptsByCategory":{"SC":99,"ST":99,"PWD":99}},
                  {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
                  {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
                ]}""", true);

        // 4. Closed and 5. draft (unpublished) examinations
        exam(new ExamUpsertRequest("STATE-TET-26", "STATE", "STATE-TET",
                "State Teacher Eligibility Test 2026", "Eligibility test for school teachers.",
                "Graduate with B.Ed.", "GRADUATION", null, now.minus(Duration.ofDays(60)), now.minus(Duration.ofDays(5)), 50000, false,
                List.of("English", "Hindi"), metroCities.subList(0, 3), List.of(doc("GRADUATION_MARKSHEET", true)), List.of()),
                """
                {"asOnDate":"2026-07-01","rules":[{"type":"QUALIFICATION","minLevel":"GRADUATION"}]}""", true);
        exam(new ExamUpsertRequest("NURSING-27", "NTA", "NURSING",
                "National Nursing Entrance Test 2027 (draft)", "Draft examination - not yet published.",
                "Class 12 with Science.", "CLASS_12", null, now.plus(Duration.ofDays(30)), now.plus(Duration.ofDays(60)), 75000, false,
                List.of("English", "Hindi"), metroCities.subList(0, 4), List.of(doc("CLASS_12_MARKSHEET", true)), List.of()),
                """
                {"asOnDate":"2027-12-31","rules":[{"type":"QUALIFICATION","minLevel":"CLASS_12"},{"type":"AGE","minAge":17,"maxAge":35}]}""", false);

        seedEngineeringExams(now);

        // Administrators
        admin("admin", "Platform Administrator", "Admin@12345", "SUPER_ADMIN");
        admin("examadmin", "Exam Configuration Officer", "Exam@12345", "EXAM_ADMIN");
        admin("reviewer", "Eligibility Review Officer", "Review@12345", "REVIEWER");
        admin("finance", "Finance Officer", "Finance@12345", "FINANCE");

        // Pre-registered candidates
        candidate("999900000101", "ananya.iyer@noep.test", Category.GEN, false);
        CandidateProfile vikram = candidate("999900000102", "vikram.rao@noep.test", Category.OBC, false);
        for (int i = 0; i < pastBankExams.length; i++) {
            ExamApplication a = new ExamApplication();
            a.setCandidateId(vikram.getId());
            a.setExamId(pastBankExams[i]);
            a.setDedupeKey(vikram.getId() + ":" + pastBankExams[i]);
            a.setStatus(ApplicationStatus.SUBMITTED);
            a.setEligibilityStatus("ELIGIBLE");
            a.setDeclaredQualification(QualificationLevel.GRADUATION);
            a.setExamLanguage("English");
            a.setPaymentStatus(PaymentStatus.PAID);
            a.setPreferencesSaved(true);
            Instant at = Instant.parse((2022 + i) + "-07-15T10:00:00Z");
            a.setCreatedAt(at);
            a.setUpdatedAt(at);
            a.setSubmittedAt(at);
            a.setDocumentsFetchedAt(at);
            a.setApplicationNumber(sequences.nextApplicationNumber("IBPS-PO-" + (22 + i)));
            applications.save(a);
        }
        log.info("Demo data loaded: 11 examinations, 4 admin accounts, 2 registered candidates (password {})", DEMO_PASSWORD);
    }

    /**
     * JEE Main and GATE. Idempotent (each exam is added only if its code is missing), so it also runs on an
     * existing database without touching any candidate, application or payment records.
     */
    private void seedEngineeringExams(Instant now) {
        if (bodies.findByCode("GATE").isEmpty()) {
            body("GATE", "GATE Organising Institute (IISc / IITs)");
        }
        List<CityDto> cities = List.of(city("Delhi", "Delhi"), city("Mumbai", "Maharashtra"), city("Chennai", "Tamil Nadu"),
                city("Kolkata", "West Bengal"), city("Bengaluru", "Karnataka"), city("Hyderabad", "Telangana"),
                city("Kanpur", "Uttar Pradesh"), city("Roorkee", "Uttarakhand"), city("Guwahati", "Assam"), city("Pune", "Maharashtra"),
                city("Patna", "Bihar"), city("Bhubaneswar", "Odisha"));

        // JEE Main: Class 12 (PCM) passed in 2025-2027, no age limit, fee slabs by gender / category / PwD
        if (examinations.findByCode("JEE-MAIN-27").isEmpty()) {
            exam(new ExamUpsertRequest("JEE-MAIN-27", "NTA", "JEE-MAIN",
                    "Joint Entrance Examination (Main) 2027",
                    "National entrance test for B.E./B.Tech admissions to NITs, IIITs and centrally funded institutions; qualifying test for JEE Advanced.",
                    "Class 12 with Physics, Chemistry and Mathematics passed in 2025 or later (at most 3 consecutive years). No age limit.",
                    "CLASS_12",
                    "Computer-based test in 13 languages. Paper 1 (B.E./B.Tech). Carry the admit card and an original photo ID.",
                    now.minus(Duration.ofDays(7)), now.plus(Duration.ofDays(30)), 100000, false,
                    List.of("English", "Hindi", "Assamese", "Bengali", "Gujarati", "Kannada", "Malayalam", "Marathi", "Odia", "Punjabi", "Tamil", "Telugu", "Urdu"),
                    cities,
                    List.of(doc("CLASS_10_MARKSHEET", true), doc("CLASS_12_MARKSHEET", true), doc("CATEGORY_CERTIFICATE", false), doc("PWD_CERTIFICATE", false)),
                    List.of(fee("FEMALE_FEE", "Female candidates", "GENDER", "F", "FIXED_FEE", 80000),
                            fee("OBC_FEE", "OBC-NCL concession", "CATEGORY", "OBC", "FIXED_FEE", 90000),
                            fee("EWS_FEE", "EWS concession", "CATEGORY", "EWS", "FIXED_FEE", 90000),
                            fee("SC_FEE", "SC concession", "CATEGORY", "SC", "FIXED_FEE", 50000),
                            fee("ST_FEE", "ST concession", "CATEGORY", "ST", "FIXED_FEE", 50000),
                            fee("PWD_FEE", "PwD concession", "PWD", "true", "FIXED_FEE", 50000))),
                    """
                    {"asOnDate":"2027-01-01","rules":[
                      {"type":"QUALIFICATION","minLevel":"CLASS_12"},
                      {"type":"PASSING_YEAR","qualification":"CLASS_12","minYear":2025,"maxYear":2027},
                      {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
                      {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
                    ]}""", true);
            log.info("Seeded examination JEE-MAIN-27");
        }

        // GATE: graduates (engineering / science), no age limit, half fee for women / SC / ST / PwD
        if (examinations.findByCode("GATE-27").isEmpty()) {
            exam(new ExamUpsertRequest("GATE-27", "GATE", "GATE",
                    "Graduate Aptitude Test in Engineering (GATE) 2027",
                    "National test for postgraduate admissions (M.Tech / M.E. / direct Ph.D.) with MHRD scholarship and for PSU recruitment.",
                    "Bachelor's degree in engineering, technology, science, commerce or arts (or in the final year). No age limit. Score valid for 3 years.",
                    "GRADUATION",
                    "Computer-based test in English. Choose up to two test papers after submission. Virtual calculator only.",
                    now.minus(Duration.ofDays(2)), now.plus(Duration.ofDays(35)), 180000, false,
                    List.of("English"),
                    cities,
                    List.of(doc("CLASS_10_MARKSHEET", true), doc("GRADUATION_MARKSHEET", true), doc("CATEGORY_CERTIFICATE", false), doc("PWD_CERTIFICATE", false)),
                    List.of(fee("FEMALE_HALF", "Female candidates (50% concession)", "GENDER", "F", "PERCENT_OFF", 50),
                            fee("SC_HALF", "SC candidates (50% concession)", "CATEGORY", "SC", "PERCENT_OFF", 50),
                            fee("ST_HALF", "ST candidates (50% concession)", "CATEGORY", "ST", "PERCENT_OFF", 50),
                            fee("PWD_HALF", "PwD candidates (50% concession)", "PWD", "true", "PERCENT_OFF", 50))),
                    """
                    {"asOnDate":"2027-02-01","rules":[
                      {"type":"QUALIFICATION","minLevel":"GRADUATION"},
                      {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
                      {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
                    ]}""", true);
            log.info("Seeded examination GATE-27");
        }
        seedPapers();
    }

    /** Papers / subjects for JEE Main and GATE; added only when the exam has none configured yet. */
    private void seedPapers() {
        examinations.findByCode("JEE-MAIN-27").filter(e -> e.getPapers().isEmpty()).ifPresent(e -> {
            examConfig.configurePapers(e.getId(), new PaperConfigRequest(3, true, List.of(
                    paper("P1", "Paper 1 – B.E. / B.Tech.", "Engineering"),
                    paper("P2A", "Paper 2A – B.Arch.", "Architecture"),
                    paper("P2B", "Paper 2B – B.Planning", "Planning"))));
            log.info("Configured papers for JEE-MAIN-27");
        });
        examinations.findByCode("GATE-27").filter(e -> e.getPapers().isEmpty()).ifPresent(e -> {
            examConfig.configurePapers(e.getId(), new PaperConfigRequest(2, true, List.of(
                    paper("CS", "Computer Science and Information Technology", "Engineering"),
                    paper("DA", "Data Science and Artificial Intelligence", "Engineering"),
                    paper("EC", "Electronics and Communication Engineering", "Engineering"),
                    paper("EE", "Electrical Engineering", "Engineering"),
                    paper("ME", "Mechanical Engineering", "Engineering"),
                    paper("CE", "Civil Engineering", "Engineering"),
                    paper("CH", "Chemical Engineering", "Engineering"),
                    paper("IN", "Instrumentation Engineering", "Engineering"),
                    paper("AE", "Aerospace Engineering", "Engineering"),
                    paper("BT", "Biotechnology", "Engineering"),
                    paper("MT", "Metallurgical Engineering", "Engineering"),
                    paper("PI", "Production and Industrial Engineering", "Engineering"),
                    paper("XE", "Engineering Sciences", "Engineering"),
                    paper("MA", "Mathematics", "Science"),
                    paper("PH", "Physics", "Science"),
                    paper("CY", "Chemistry", "Science"),
                    paper("ST", "Statistics", "Science"),
                    paper("XL", "Life Sciences", "Science"),
                    paper("XH", "Humanities and Social Sciences", "Humanities"))));
            log.info("Configured papers for GATE-27");
        });
    }

    private static PaperDto paper(String code, String name, String stream) {
        return new PaperDto(code, name, stream, true);
    }

    private void body(String code, String name) {
        ExamBody b = new ExamBody();
        b.setCode(code);
        b.setName(name);
        b.setCreatedAt(Instant.now());
        bodies.save(b);
    }

    private Long exam(ExamUpsertRequest req, String rulesJson, boolean publish) {
        ExamView v = examConfig.create(req);
        if (rulesJson != null) {
            examConfig.addRuleVersion(v.id(), rulesJson, true, "seed");
        }
        if (publish) {
            examConfig.setPublished(v.id(), true);
        }
        return v.id();
    }

    private void admin(String username, String name, String password, String role) {
        AdminUser a = new AdminUser();
        a.setUsername(username);
        a.setFullName(name);
        a.setPasswordHash(encoder.encode(password));
        a.setActive(true);
        a.setCreatedAt(Instant.now());
        a.setRoles(Set.of(roles.findByName(role).orElseThrow()));
        admins.save(a);
    }

    private CandidateProfile candidate(String identityNumber, String email, Category category, boolean pwd) {
        SyntheticIdentityRegistry.Persona p = registry.byIdentityNumber(identityNumber).orElseThrow();
        Instant now = Instant.now();
        RegistrationSession s = new RegistrationSession();
        s.setId(UUID.randomUUID().toString());
        s.setStatus(RegistrationStatus.COMPLETED);
        s.setMobile(p.mobile());
        s.setEmail(email);
        s.setMaskedIdentityRef(p.maskedIdentityRef());
        s.setVerificationRef("UIDAI-AUTH-SEED-" + identityNumber.substring(8));
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        s.setExpiresAt(now);
        s = registrationSessions.save(s);

        CandidateProfile c = new CandidateProfile();
        c.setNeid(neids.next());
        c.setFullName(p.name());
        c.setDateOfBirth(p.dateOfBirth());
        c.setGender(p.gender());
        c.setCategory(category);
        c.setPwd(pwd);
        c.setEmail(email);
        c.setMobile(p.mobile());
        c.setIdentityHash(Hashing.hmacSha256Hex(props.security().identityPepper(), p.uidToken()));
        c.setMaskedIdentityRef(p.maskedIdentityRef());
        c.setDigilockerRef(p.digiLockerId());
        c.setIdentityVerified(true);
        c.setProfileSource("DIGILOCKER");
        c.setStatus("ACTIVE");
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        candidates.save(c);

        CandidateAuth auth = new CandidateAuth();
        auth.setCandidateId(c.getId());
        auth.setPasswordHash(encoder.encode(DEMO_PASSWORD));
        auth.setPasswordUpdatedAt(now);
        candidateAuth.save(auth);

        IdentityVerification v = new IdentityVerification();
        v.setRegistrationSessionId(s.getId());
        v.setCandidateId(c.getId());
        v.setProvider("MOCK_UIDAI");
        v.setMethod("AADHAAR_OTP");
        v.setStatus("SUCCESS");
        v.setVerificationRef(s.getVerificationRef());
        v.setMaskedIdentityRef(p.maskedIdentityRef());
        v.setVerifiedAt(now);
        verifications.save(v);
        s.setCandidateId(c.getId());
        log.info("Seeded candidate {} NEID={} login={}", p.name(), c.getNeid(), email);
        return c;
    }

    private static CityDto city(String name, String state) {
        return new CityDto(null, name, state, true);
    }

    private static DocumentDto doc(String type, boolean mandatory) {
        return new DocumentDto(type, mandatory, null);
    }

    private static FeeRuleDto fee(String code, String desc, String condType, String condValue, String adjType, long value) {
        return new FeeRuleDto(code, desc, condType, condValue, adjType, value);
    }
}
