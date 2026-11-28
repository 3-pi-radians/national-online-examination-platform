package org.noep.sa1.examconfig;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa1.examconfig.rules.RulePackage;
import org.noep.sa1.examconfig.rules.RulePackageParser;
import org.noep.sa1.examconfig.web.ExamDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Exam configuration service. Admin operations (create/update/publish/rule versions) and the read
 * API used by SA1 (catalogue, active rule package, cities, fee rules).
 */
@Service
@RequiredArgsConstructor
public class ExamConfigService {

    private static final Set<String> FEE_CONDITIONS = Set.of("CATEGORY", "GENDER", "PWD");
    private static final Set<String> FEE_ADJUSTMENTS = Set.of("WAIVE", "PERCENT_OFF", "FIXED_FEE");

    private final ExaminationRepository exams;
    private final ExamBodyRepository bodies;
    private final EligibilityRuleVersionRepository ruleVersions;
    private final RulePackageParser parser;
    private final AuditService audit;

    public record ActiveRules(EligibilityRuleVersion version, RulePackage rulePackage) {}

    // ---------------- read API (SA1) ----------------

    @Transactional(readOnly = true)
    public List<ExamView> publishedCatalogue() {
        Instant now = Instant.now();
        return exams.findByPublishedTrueOrderByApplicationCloseAtAsc().stream()
                .map(e -> ExamView.of(e, now, activeVersionNo(e.getId()), false)).toList();
    }

    @Transactional(readOnly = true)
    public ExamView publishedExam(String code) {
        Examination e = exams.findByCode(code).filter(Examination::isPublished)
                .orElseThrow(() -> ApiException.notFound("Examination"));
        return ExamView.of(e, Instant.now(), activeVersionNo(e.getId()), false);
    }

    @Transactional(readOnly = true)
    public Examination requireExam(Long id) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        // initialise lazy collections for callers outside this transaction
        e.getCities().size();
        e.getLanguages().size();
        e.getRequiredDocuments().size();
        e.getFeeRules().size();
        e.getShifts().size();
        e.getPapers().size();
        return e;
    }

    @Transactional(readOnly = true)
    public ActiveRules activeRules(Long examId) {
        EligibilityRuleVersion v = ruleVersions.findByExamIdAndActiveTrue(examId).orElseThrow(() ->
                ApiException.unprocessable("NO_ACTIVE_RULES", "Eligibility rules are not configured for this examination"));
        return new ActiveRules(v, parser.parse(v.getRulesJson()));
    }

    @Transactional(readOnly = true)
    public List<Long> examIdsInSeries(String seriesCode) {
        return exams.findBySeriesCode(seriesCode).stream().map(Examination::getId).toList();
    }

    private Integer activeVersionNo(Long examId) {
        return ruleVersions.findByExamIdAndActiveTrue(examId).map(EligibilityRuleVersion::getVersionNo).orElse(null);
    }

    // ---------------- admin API ----------------

    @Transactional(readOnly = true)
    public List<ExamView> allForAdmin() {
        Instant now = Instant.now();
        return exams.findAllByOrderByCreatedAtDesc().stream()
                .map(e -> ExamView.of(e, now, activeVersionNo(e.getId()), true)).toList();
    }

    @Transactional(readOnly = true)
    public ExamView adminView(Long id) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        return ExamView.of(e, Instant.now(), activeVersionNo(id), true);
    }

    @Transactional
    public ExamView create(ExamUpsertRequest req) {
        if (exams.findByCode(req.code()).isPresent()) {
            throw ApiException.conflict("EXAM_CODE_EXISTS", "An examination with this code already exists");
        }
        Examination e = new Examination();
        e.setCode(req.code());
        e.setCreatedAt(Instant.now());
        apply(e, req);
        exams.save(e);
        audit.record("EXAM_CREATED", "EXAMINATION", e.getId(), "code=" + e.getCode());
        return ExamView.of(e, Instant.now(), null, true);
    }

    @Transactional
    public ExamView update(Long id, ExamUpsertRequest req) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        if (!e.getCode().equals(req.code())) {
            throw ApiException.badRequest("EXAM_CODE_IMMUTABLE", "The examination code cannot be changed");
        }
        apply(e, req);
        audit.record("EXAM_UPDATED", "EXAMINATION", e.getId(), "code=" + e.getCode());
        return ExamView.of(e, Instant.now(), activeVersionNo(id), true);
    }

    @Transactional
    public ExamView setPublished(Long id, boolean published) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        if (published) {
            if (ruleVersions.findByExamIdAndActiveTrue(id).isEmpty()) {
                throw ApiException.unprocessable("NO_ACTIVE_RULES", "Activate an eligibility rule version before publishing");
            }
            if (e.getCities().stream().noneMatch(ExamCity::isActive)) {
                throw ApiException.unprocessable("NO_CITIES", "Configure at least one active examination city before publishing");
            }
        }
        e.setPublished(published);
        e.setUpdatedAt(Instant.now());
        audit.record(published ? "EXAM_PUBLISHED" : "EXAM_UNPUBLISHED", "EXAMINATION", id, "code=" + e.getCode());
        return ExamView.of(e, Instant.now(), activeVersionNo(id), true);
    }

    /**
     * Replaces the paper / subject list. Papers are merged by code (never deleted while applications may refer to
     * them: removed codes are deactivated), so existing applications keep a valid reference.
     */
    @Transactional
    public ExamView configurePapers(Long id, PaperConfigRequest req) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (PaperDto p : req.papers()) {
            if (!seen.add(p.code())) {
                throw ApiException.badRequest("DUPLICATE_PAPER", "Paper code " + p.code() + " is listed twice");
            }
        }
        long active = req.papers().stream().filter(PaperDto::active).count();
        if (req.maxPapers() > 0 && active == 0) {
            throw ApiException.badRequest("NO_PAPERS", "Add at least one active paper or set the maximum to 0");
        }
        if (req.maxPapers() > active && active > 0) {
            throw ApiException.badRequest("MAX_PAPERS_TOO_HIGH", "The maximum cannot exceed the number of active papers (" + active + ")");
        }
        java.util.Map<String, ExamPaper> existing = new java.util.HashMap<>();
        e.getPapers().forEach(p -> existing.put(p.getCode(), p));
        int order = 0;
        for (PaperDto dto : req.papers()) {
            ExamPaper p = existing.remove(dto.code());
            if (p == null) {
                p = new ExamPaper();
                p.setExam(e);
                p.setCode(dto.code());
                e.getPapers().add(p);
            }
            p.setName(dto.name());
            p.setStream(dto.stream());
            p.setActive(dto.active());
            p.setSortOrder(order++);
        }
        existing.values().forEach(p -> p.setActive(false));
        e.setMaxPapers(req.maxPapers());
        e.setFeePerPaper(req.feePerPaper());
        e.setUpdatedAt(Instant.now());
        exams.flush();
        audit.record("EXAM_PAPERS_CONFIGURED", "EXAMINATION", id,
                "max=" + req.maxPapers() + " perPaperFee=" + req.feePerPaper() + " papers=" + active);
        return ExamView.of(e, Instant.now(), activeVersionNo(id), true);
    }

    /** Replaces the stages / shifts of an exam (merged by code; removed codes are deactivated). */
    @Transactional
    public ExamView configureShifts(Long id, ShiftConfigRequest req) {
        Examination e = exams.findById(id).orElseThrow(() -> ApiException.notFound("Examination"));
        Set<String> seen = new HashSet<>();
        for (ShiftDto s : req.shifts()) {
            if (!seen.add(s.code())) {
                throw ApiException.badRequest("DUPLICATE_SHIFT", "Shift code " + s.code() + " is listed twice");
            }
        }
        Map<String, ExamShift> existing = new HashMap<>();
        e.getShifts().forEach(s -> existing.put(s.getCode(), s));
        int order = 0;
        for (ShiftDto dto : req.shifts()) {
            ExamShift s = existing.remove(dto.code());
            if (s == null) {
                s = new ExamShift();
                s.setExam(e);
                s.setCode(dto.code());
                e.getShifts().add(s);
            }
            s.setStage(dto.stage());
            s.setStartsAt(dto.startsAt());
            s.setDurationMinutes(dto.durationMinutes());
            s.setActive(dto.active());
            s.setSortOrder(order++);
        }
        existing.values().forEach(s -> s.setActive(false));
        e.setUpdatedAt(Instant.now());
        exams.flush();
        audit.record("EXAM_SHIFTS_CONFIGURED", "EXAMINATION", id, "shifts=" + req.shifts().size());
        return ExamView.of(e, Instant.now(), activeVersionNo(id), true);
    }

    @Transactional(readOnly = true)
    public List<RuleVersionView> ruleVersions(Long examId) {
        return ruleVersions.findByExamIdOrderByVersionNoDesc(examId).stream().map(RuleVersionView::of).toList();
    }

    /** Stores a new immutable rule version (validated); optionally makes it the active one. */
    @Transactional
    public RuleVersionView addRuleVersion(Long examId, String rulesJson, boolean activate, String createdBy) {
        Examination e = exams.findById(examId).orElseThrow(() -> ApiException.notFound("Examination"));
        RulePackage pkg = parser.parse(rulesJson);
        int next = ruleVersions.findTopByExamIdOrderByVersionNoDesc(examId).map(v -> v.getVersionNo() + 1).orElse(1);
        EligibilityRuleVersion v = new EligibilityRuleVersion();
        v.setExam(e);
        v.setVersionNo(next);
        v.setRulesJson(parser.toJson(pkg));
        v.setCreatedBy(createdBy);
        v.setCreatedAt(Instant.now());
        v.setActive(false);
        ruleVersions.save(v);
        audit.record("RULE_VERSION_CREATED", "EXAMINATION", examId, "version=" + next);
        if (activate) {
            activate(examId, v.getId());
        }
        return RuleVersionView.of(v);
    }

    @Transactional
    public RuleVersionView activate(Long examId, Long versionId) {
        EligibilityRuleVersion target = ruleVersions.findById(versionId)
                .filter(v -> v.getExam().getId().equals(examId))
                .orElseThrow(() -> ApiException.notFound("Rule version"));
        ruleVersions.findByExamIdAndActiveTrue(examId).ifPresent(v -> {
            v.setActive(false);
            ruleVersions.saveAndFlush(v);
        });
        target.setActive(true);
        audit.record("RULE_VERSION_ACTIVATED", "EXAMINATION", examId, "version=" + target.getVersionNo());
        return RuleVersionView.of(target);
    }

    // ---------------- helpers ----------------

    private void apply(Examination e, ExamUpsertRequest req) {
        if (!req.applicationCloseAt().isAfter(req.applicationOpenAt())) {
            throw ApiException.badRequest("INVALID_WINDOW", "Application closing date must be after the opening date");
        }
        QualificationLevel level;
        try {
            level = QualificationLevel.valueOf(req.requiredQualification());
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("INVALID_QUALIFICATION", "Unknown qualification level");
        }
        ExamBody body = bodies.findByCode(req.examBodyCode())
                .orElseThrow(() -> ApiException.badRequest("UNKNOWN_EXAM_BODY", "Unknown examination body"));

        e.setExamBody(body);
        e.setSeriesCode(req.seriesCode());
        e.setName(req.name().trim());
        e.setDescription(req.description());
        e.setEligibilitySummary(req.eligibilitySummary());
        e.setRequiredQualification(level);
        e.setInstructions(req.instructions());
        e.setApplicationOpenAt(req.applicationOpenAt());
        e.setApplicationCloseAt(req.applicationCloseAt());
        e.setBaseFeePaise(req.baseFeePaise());
        e.setAllowMultipleApplications(req.allowMultipleApplications());
        e.setUpdatedAt(Instant.now());

        // languages: replace
        Set<String> langs = new LinkedHashSet<>();
        req.languages().forEach(l -> langs.add(l.trim()));
        e.getLanguages().removeIf(l -> !langs.contains(l.getLanguage()));
        Set<String> existingLangs = new HashSet<>();
        e.getLanguages().forEach(l -> existingLangs.add(l.getLanguage()));
        langs.stream().filter(l -> !existingLangs.contains(l)).forEach(l -> e.getLanguages().add(new ExamLanguage(e, l)));

        // cities: upsert by name; cities missing from the request are deactivated (never deleted,
        // because existing applications may reference them)
        Map<String, CityDto> byName = new LinkedHashMap<>();
        for (CityDto c : req.cities()) {
            if (byName.put(c.cityName().trim().toLowerCase(), c) != null) {
                throw ApiException.badRequest("DUPLICATE_CITY", "City listed twice: " + c.cityName());
            }
        }
        for (ExamCity city : e.getCities()) {
            CityDto dto = byName.remove(city.getCityName().toLowerCase());
            if (dto == null) {
                city.setActive(false);
            } else {
                city.setStateName(dto.stateName().trim());
                city.setActive(dto.active());
            }
        }
        byName.values().forEach(c -> e.getCities().add(new ExamCity(e, c.cityName().trim(), c.stateName().trim(), c.active())));

        // required documents: merge in place (clearing and re-adding the same keys would make Hibernate
        // insert before deleting and violate the (exam_id, doc_type) unique constraint)
        Map<DocType, Boolean> wantedDocs = new LinkedHashMap<>();
        if (req.requiredDocuments() != null) {
            for (DocumentDto d : req.requiredDocuments()) {
                if (!DocType.isKnown(d.docType())) {
                    throw ApiException.badRequest("UNKNOWN_DOC_TYPE", "Unknown document type " + d.docType());
                }
                wantedDocs.putIfAbsent(DocType.valueOf(d.docType()), d.mandatory());
            }
        }
        e.getRequiredDocuments().removeIf(d -> !wantedDocs.containsKey(d.getDocType()));
        for (ExamRequiredDocument d : e.getRequiredDocuments()) {
            d.setMandatory(wantedDocs.remove(d.getDocType()));
        }
        wantedDocs.forEach((type, mandatory) -> e.getRequiredDocuments().add(new ExamRequiredDocument(e, type, mandatory)));

        // fee rules: validated, merged in place by rule code
        Map<String, FeeRuleDto> wantedFees = new LinkedHashMap<>();
        if (req.feeRules() != null) {
            for (FeeRuleDto f : req.feeRules()) {
                validateFeeRule(f);
                if (wantedFees.put(f.ruleCode(), f) != null) {
                    throw ApiException.badRequest("DUPLICATE_FEE_RULE", "Fee rule code used twice: " + f.ruleCode());
                }
            }
        }
        e.getFeeRules().removeIf(r -> !wantedFees.containsKey(r.getRuleCode()));
        for (FeeRule r : e.getFeeRules()) {
            copyFee(r, wantedFees.remove(r.getRuleCode()));
        }
        wantedFees.values().forEach(f -> {
            FeeRule rule = new FeeRule();
            rule.setExam(e);
            rule.setRuleCode(f.ruleCode());
            copyFee(rule, f);
            e.getFeeRules().add(rule);
        });
    }

    private static void copyFee(FeeRule rule, FeeRuleDto f) {
        rule.setDescription(f.description());
        rule.setConditionType(f.conditionType());
        rule.setConditionValue(f.conditionValue());
        rule.setAdjustmentType(f.adjustmentType());
        rule.setAdjustmentValue(f.adjustmentValue());
    }

    private static void validateFeeRule(FeeRuleDto f) {
        if (!FEE_CONDITIONS.contains(f.conditionType())) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "conditionType must be one of " + FEE_CONDITIONS);
        }
        if (!FEE_ADJUSTMENTS.contains(f.adjustmentType())) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "adjustmentType must be one of " + FEE_ADJUSTMENTS);
        }
        if ("CATEGORY".equals(f.conditionType()) && Arrays.stream(Category.values()).noneMatch(c -> c.name().equals(f.conditionValue()))) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "Unknown category " + f.conditionValue());
        }
        if ("GENDER".equals(f.conditionType()) && !Set.of("M", "F", "T").contains(f.conditionValue())) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "Gender must be M, F or T");
        }
        if ("PWD".equals(f.conditionType()) && !"true".equals(f.conditionValue())) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "PWD rules must use conditionValue 'true'");
        }
        if ("PERCENT_OFF".equals(f.adjustmentType()) && f.adjustmentValue() > 100) {
            throw ApiException.badRequest("INVALID_FEE_RULE", "Percentage concession cannot exceed 100");
        }
    }
}
