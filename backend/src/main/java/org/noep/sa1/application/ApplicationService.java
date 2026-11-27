package org.noep.sa1.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Money;
import org.noep.common.util.Refs;
import org.noep.sa1.application.ApplicationViews.*;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.consent.ConsentService;
import org.noep.sa1.documents.DocumentImportService;
import org.noep.sa1.documents.DocumentView;
import org.noep.sa1.documents.EducationDocumentReference;
import org.noep.sa1.documents.EducationDocumentRepository;
import org.noep.sa1.eligibility.*;
import org.noep.sa1.fee.FeeAssessment;
import org.noep.sa1.fee.FeeAssessmentRepository;
import org.noep.sa1.fee.FeeCalculator;
import org.noep.sa1.notification.NotificationService;
import org.noep.sa1.payment.PaymentService;
import org.noep.sa1.registration.RegistrationDtos.AuthorizationView;
import org.noep.sa1.examconfig.ExamCity;
import org.noep.sa1.examconfig.ExamPaper;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExamRequiredDocument;
import org.noep.sa1.examconfig.Examination;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa1.examconfig.rules.RuleSpec;
import org.noep.sa1.examconfig.rules.RuleType;
import org.noep.sa4.gateway.api.DigiLockerGateway;
import org.noep.sa4.gateway.api.GatewayException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Exam-specific application workflow for a registered candidate (always linked to the NEID):
 * select exam → DigiLocker documents → eligibility → city preferences → fee → payment/waiver → submit.
 * Every step is validated on the server; the client can only request transitions.
 */
@Service
@RequiredArgsConstructor
public class ApplicationService {

    private static final String DIGILOCKER = "DIGILOCKER";

    private final ExamApplicationRepository applications;
    private final CandidateRepository candidates;
    private final ExamConfigService examConfig;
    private final DigiLockerGateway digiLocker;
    private final DocumentImportService documentImport;
    private final EducationDocumentRepository documents;
    private final EligibilityEngine engine;
    private final EligibilityEvaluationRepository evaluations;
    private final FeeCalculator feeCalculator;
    private final FeeAssessmentRepository fees;
    private final PaymentService payments;
    private final NumberSequences sequences;
    private final ConsentService consents;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ObjectMapper mapper;

    // ---------------- Step 1-2: select examination ----------------

    @Transactional
    public ApplicationDetail create(Long candidateId, CreateApplicationRequest req) {
        CandidateProfile c = candidate(candidateId);
        Examination exam = examConfig.requireExam(req.examId());
        if (!exam.isPublished()) {
            throw ApiException.notFound("Examination");
        }
        if (!exam.isApplicationWindowOpen(Instant.now())) {
            throw ApiException.unprocessable("APPLICATION_WINDOW_CLOSED",
                    "Applications for " + exam.getName() + " are not open at this time");
        }
        if (exam.getLanguages().stream().noneMatch(l -> l.getLanguage().equals(req.examLanguage()))) {
            throw ApiException.badRequest("INVALID_LANGUAGE", "This language is not offered for the examination");
        }
        String dedupe = exam.isAllowMultipleApplications()
                ? candidateId + ":" + exam.getId() + ":" + Refs.token().substring(0, 8)
                : candidateId + ":" + exam.getId();
        Optional<ExamApplication> existing = applications.findByDedupeKey(dedupe);
        if (existing.isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_APPLICATION",
                    "You have already started an application for this examination",
                    Map.of("applicationId", existing.get().getId()));
        }
        Instant now = Instant.now();
        ExamApplication a = new ExamApplication();
        a.setDedupeKey(dedupe);
        a.setCandidateId(c.getId());
        a.setExamId(exam.getId());
        a.setStatus(ApplicationStatus.DRAFT);
        a.setDeclaredQualification(QualificationLevel.valueOf(req.declaredQualification()));
        a.setExamLanguage(req.examLanguage());
        a.setPaymentStatus(PaymentStatus.NOT_STARTED);
        a.setCreatedAt(now);
        a.setUpdatedAt(now);
        try {
            applications.saveAndFlush(a);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("DUPLICATE_APPLICATION", "You have already started an application for this examination");
        }
        audit.record("APPLICATION_CREATED", "APPLICATION", a.getId(), "exam=" + exam.getCode() + " neid=" + c.getNeid());
        return detail(c, a, exam);
    }

    @Transactional(readOnly = true)
    public List<ApplicationSummary> list(Long candidateId) {
        return applications.findByCandidateIdOrderByCreatedAtDesc(candidateId).stream().map(this::summary).toList();
    }

    @Transactional(readOnly = true)
    public ApplicationDetail get(Long candidateId, Long id) {
        ExamApplication a = owned(candidateId, id);
        return detail(candidate(candidateId), a, examConfig.requireExam(a.getExamId()));
    }

    // ---------------- Step 3: DigiLocker documents ----------------

    @Transactional
    public AuthorizationView startDocuments(Long candidateId, Long id) {
        ExamApplication a = owned(candidateId, id);
        assertEditable(a);
        CandidateProfile c = candidate(candidateId);
        String state = Refs.token().substring(0, 24);
        try {
            var req = digiLocker.startAuthorization(DigiLockerGateway.Scope.DOCUMENTS, c.getDigilockerRef(), state);
            a.setDigilockerState(state);
            a.setUpdatedAt(Instant.now());
            return new AuthorizationView(req.authorizationUrl(), state);
        } catch (GatewayException e) {
            throw gatewayError(e);
        }
    }

    @Transactional(noRollbackFor = ApiException.class)
    public ApplicationDetail documentsCallback(Long candidateId, Long id, DocumentsCallbackRequest req) {
        ExamApplication a = owned(candidateId, id);
        assertEditable(a);
        if (a.getDigilockerState() == null || !a.getDigilockerState().equals(req.state())) {
            throw ApiException.badRequest("STATE_MISMATCH", "The DigiLocker response does not match this application");
        }
        a.setDigilockerState(null);
        CandidateProfile c = candidate(candidateId);
        Examination exam = examConfig.requireExam(a.getExamId());
        String purpose = "Share my educational and category/PwD documents from DigiLocker for my application to " + exam.getName();
        if (req.error() != null || req.code() == null) {
            consents.record(ConsentService.DIGILOCKER_DOCUMENTS, purpose, DIGILOCKER, false, c.getId(), null, a.getId());
            throw ApiException.unprocessable("DIGILOCKER_CONSENT_DENIED",
                    "You cancelled the DigiLocker request. Documents are needed to check eligibility; please try again.");
        }
        List<DigiLockerGateway.IssuedDocument> issued;
        try {
            var token = digiLocker.exchangeCode(req.code(), req.state());
            issued = digiLocker.fetchIssuedDocuments(token.token());
        } catch (GatewayException e) {
            audit.record("DOCUMENT_FETCH_FAILED", "APPLICATION", a.getId(), "type=" + e.getType());
            throw gatewayError(e);
        }
        consents.record(ConsentService.DIGILOCKER_DOCUMENTS, purpose, DIGILOCKER, true, c.getId(), null, a.getId());
        documentImport.importDocuments(c, issued, DIGILOCKER);
        Instant now = Instant.now();
        a.setDocumentsFetchedAt(now);
        a.setUpdatedAt(now);
        if (a.getStatus() == ApplicationStatus.DRAFT) {
            a.setStatus(ApplicationStatus.DOCUMENTS_FETCHED);
        }
        audit.record("DOCUMENTS_FETCHED", "APPLICATION", a.getId(), "count=" + issued.size());
        return detail(c, a, exam);
    }

    // ---------------- Step 4: eligibility ----------------

    @Transactional
    public ApplicationDetail evaluateEligibility(Long candidateId, Long id) {
        ExamApplication a = owned(candidateId, id);
        assertEditable(a);
        if (a.getDocumentsFetchedAt() == null) {
            throw ApiException.unprocessable("DOCUMENTS_REQUIRED", "Retrieve your documents from DigiLocker first");
        }
        CandidateProfile c = candidate(candidateId);
        Examination exam = examConfig.requireExam(a.getExamId());
        ExamConfigService.ActiveRules rules = examConfig.activeRules(exam.getId());

        Map<DocType, CandidateFacts.DocFact> docFacts = new EnumMap<>(DocType.class);
        for (EducationDocumentReference d : documents.findByCandidateIdOrderByDocTypeAsc(c.getId())) {
            docFacts.put(d.getDocType(), new CandidateFacts.DocFact("VERIFIED".equals(d.getVerificationStatus()),
                    d.isNameMatchesProfile(), d.getPassingYear(), d.getPercentage()));
        }
        Map<String, Integer> attempts = new HashMap<>();
        for (RuleSpec r : rules.rulePackage().rules()) {
            if (r.type() == RuleType.ATTEMPT_LIMIT) {
                List<Long> examIds = examConfig.examIdsInSeries(r.series());
                attempts.put(r.series(), (int) applications.countByCandidateIdAndExamIdInAndStatusAndIdNot(
                        c.getId(), examIds, ApplicationStatus.SUBMITTED, a.getId()));
            }
        }
        CandidateFacts facts = new CandidateFacts(c.getDateOfBirth(), c.getGender(), c.getCategory(), c.isPwd(),
                a.getDeclaredQualification(), docFacts, attempts);
        List<DocType> mandatory = exam.getRequiredDocuments().stream().filter(ExamRequiredDocument::isMandatory)
                .map(ExamRequiredDocument::getDocType).toList();
        EligibilityDecision decision = engine.evaluate(rules.rulePackage(), facts, mandatory);

        Instant now = Instant.now();
        evaluations.retireCurrent(a.getId());
        EligibilityEvaluation ev = new EligibilityEvaluation();
        ev.setApplicationId(a.getId());
        ev.setRuleVersionId(rules.version().getId());
        ev.setRuleVersionNo(rules.version().getVersionNo());
        ev.setOutcome(decision.result().name());
        ev.setResultsJson(write(Map.of("results", decision.results(), "reasons", decision.reasons())));
        ev.setEvaluatedAt(now);
        ev.setCurrent(true);
        if (decision.result() == EligibilityDecision.Result.MANUAL_REVIEW) {
            ev.setReviewStatus("PENDING");
        }
        evaluations.save(ev);

        a.setEligibilityStatus(decision.result().name());
        a.setStatus(switch (decision.result()) {
            case ELIGIBLE -> ApplicationStatus.ELIGIBLE;
            case NOT_ELIGIBLE -> ApplicationStatus.NOT_ELIGIBLE;
            case MANUAL_REVIEW -> ApplicationStatus.UNDER_REVIEW;
        });
        a.setUpdatedAt(now);
        fees.retireCurrent(a.getId());
        audit.record("ELIGIBILITY_EVALUATED", "APPLICATION", a.getId(),
                "outcome=" + decision.result() + " ruleVersion=" + rules.version().getVersionNo());
        return detail(c, a, exam);
    }

    // ---------------- Step 5: city preferences ----------------

    @Transactional
    public ApplicationDetail savePreferences(Long candidateId, Long id, CityPreferencesRequest req) {
        ExamApplication a = owned(candidateId, id);
        requireEligible(a);
        if (a.getStatus() == ApplicationStatus.SUBMITTED) {
            throw ApiException.conflict("ALREADY_SUBMITTED", "Preferences cannot be changed after submission");
        }
        Examination exam = examConfig.requireExam(a.getExamId());
        Map<Long, ExamCity> valid = exam.getCities().stream().filter(ExamCity::isActive)
                .collect(Collectors.toMap(ExamCity::getId, x -> x));
        Set<Long> seen = new HashSet<>();
        for (Long cityId : req.cityIds()) {
            if (!seen.add(cityId)) {
                throw ApiException.badRequest("DUPLICATE_CITY", "Each city can be selected only once");
            }
            if (!valid.containsKey(cityId)) {
                throw ApiException.badRequest("INVALID_CITY", "One of the selected cities is not offered for this examination");
            }
        }
        int maxPrefs = Math.min(3, valid.size());
        if (req.cityIds().size() > maxPrefs) {
            throw ApiException.badRequest("TOO_MANY_CITIES", "Select at most " + maxPrefs + " cities");
        }
        List<String> paperCodes = validatePapers(a, exam, req.paperCodes());
        boolean papersChanged = !paperCodes.equals(a.paperCodes());
        a.getCityPreferences().clear();
        if (papersChanged) {
            a.getPapers().clear();
        }
        applications.saveAndFlush(a);
        int priority = 1;
        for (Long cityId : req.cityIds()) {
            a.getCityPreferences().add(new CityPreference(a, cityId, priority++));
        }
        if (papersChanged) {
            int p = 1;
            for (String code : paperCodes) {
                a.getPapers().add(new ApplicationPaper(a, code, p++));
            }
            // the fee depends on the number of papers: an unpaid assessment must be recalculated
            if (fees.retireCurrent(a.getId()) > 0) {
                audit.record("FEE_RESET", "APPLICATION", a.getId(), "reason=papers changed");
            }
            audit.record("PAPERS_SELECTED", "APPLICATION", a.getId(), "papers=" + paperCodes);
        }
        a.setPreferencesSaved(true);
        a.setUpdatedAt(Instant.now());
        audit.record("CITY_PREFERENCES_SAVED", "APPLICATION", a.getId(), "cities=" + req.cityIds());
        return detail(candidate(candidateId), a, exam);
    }

    /** Validates the chosen papers against the exam's active papers; papers are locked once payment has started. */
    private List<String> validatePapers(ExamApplication a, Examination exam, List<String> requested) {
        if (!exam.hasPapers()) {
            if (requested != null && !requested.isEmpty()) {
                throw ApiException.badRequest("PAPERS_NOT_OFFERED", "This examination has no paper choice");
            }
            return List.of();
        }
        List<String> codes = requested == null ? List.of() : requested;
        if (codes.isEmpty()) {
            throw ApiException.badRequest("PAPER_REQUIRED", "Select at least one paper");
        }
        if (codes.size() > exam.getMaxPapers()) {
            throw ApiException.badRequest("TOO_MANY_PAPERS", "Select at most " + exam.getMaxPapers() + " paper(s)");
        }
        if (new HashSet<>(codes).size() != codes.size()) {
            throw ApiException.badRequest("DUPLICATE_PAPER", "Each paper can be selected only once");
        }
        Set<String> active = exam.getPapers().stream().filter(ExamPaper::isActive).map(ExamPaper::getCode).collect(Collectors.toSet());
        for (String code : codes) {
            if (!active.contains(code)) {
                throw ApiException.badRequest("INVALID_PAPER", "Paper " + code + " is not offered for this examination");
            }
        }
        if (papersLocked(a) && !codes.equals(a.paperCodes())) {
            throw ApiException.conflict("PAPERS_LOCKED", "Papers cannot be changed once the fee has been paid or payment has started");
        }
        return codes;
    }

    private static boolean papersLocked(ExamApplication a) {
        return a.getStatus() == ApplicationStatus.SUBMITTED || a.getPaymentStatus() == PaymentStatus.PAID
                || a.getPaymentStatus() == PaymentStatus.PENDING || a.getPaymentStatus() == PaymentStatus.WAIVED;
    }

    // ---------------- Step 6: fee ----------------

    @Transactional
    public ApplicationDetail assessFee(Long candidateId, Long id) {
        ExamApplication a = owned(candidateId, id);
        requireEligible(a);
        CandidateProfile c = candidate(candidateId);
        Examination exam = examConfig.requireExam(a.getExamId());
        Optional<FeeAssessment> current = fees.findByApplicationIdAndIsCurrentTrue(a.getId());
        boolean locked = a.getPaymentStatus() != PaymentStatus.NOT_STARTED && a.getPaymentStatus() != PaymentStatus.CANCELLED
                && a.getPaymentStatus() != PaymentStatus.FAILED;
        if (current.isPresent() && locked) {
            return detail(c, a, exam); // fee is frozen once payment has started or completed
        }
        if (exam.hasPapers() && a.getPapers().isEmpty()) {
            throw ApiException.unprocessable("PAPER_REQUIRED", "Select your paper(s) before the fee is calculated");
        }
        FeeCalculator.FeeResult r = feeCalculator.calculate(exam, c, a.getPapers().size());
        fees.retireCurrent(a.getId());
        FeeAssessment f = new FeeAssessment();
        f.setApplicationId(a.getId());
        f.setBaseFeePaise(r.baseFeePaise());
        f.setDiscountPaise(r.discountPaise());
        f.setFinalFeePaise(r.finalFeePaise());
        f.setAppliedRule(r.appliedRuleCode());
        f.setBreakdownJson(write(r));
        f.setAssessedAt(Instant.now());
        f.setCurrent(true);
        fees.save(f);
        a.setUpdatedAt(Instant.now());
        audit.record("FEE_ASSESSED", "APPLICATION", a.getId(), "final=" + r.finalFeePaise() + " rule=" + r.appliedRuleCode());
        return detail(c, a, exam);
    }

    /** Zero-fee path: no payment transaction is created. */
    @Transactional
    public ApplicationDetail confirmFeeWaiver(Long candidateId, Long id) {
        ExamApplication a = owned(candidateId, id);
        requireEligible(a);
        FeeAssessment f = fees.findByApplicationIdAndIsCurrentTrue(a.getId())
                .orElseThrow(() -> ApiException.unprocessable("FEE_NOT_ASSESSED", "Review the examination fee first"));
        if (f.getFinalFeePaise() != 0) {
            throw ApiException.unprocessable("FEE_PAYABLE", "A fee is payable for this application");
        }
        if (!a.isPreferencesSaved()) {
            throw ApiException.unprocessable("PREFERENCES_REQUIRED", "Save your examination city preferences first");
        }
        if (a.getPaymentStatus() != PaymentStatus.WAIVED) {
            a.setPaymentStatus(PaymentStatus.WAIVED);
            a.setUpdatedAt(Instant.now());
            audit.record("FEE_WAIVED", "APPLICATION", a.getId(), "rule=" + f.getAppliedRule());
        }
        return detail(candidate(candidateId), a, examConfig.requireExam(a.getExamId()));
    }

    // ---------------- Step 8: submission ----------------

    @Transactional
    public ApplicationDetail submit(Long candidateId, Long id) {
        ExamApplication a = applications.lockById(id).filter(x -> x.getCandidateId().equals(candidateId))
                .orElseThrow(() -> ApiException.notFound("Application"));
        CandidateProfile c = candidate(candidateId);
        Examination exam = examConfig.requireExam(a.getExamId());
        if (a.getStatus() == ApplicationStatus.SUBMITTED) {
            return detail(c, a, exam); // idempotent
        }
        List<String> blockers = blockers(a, exam);
        if (!blockers.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUBMISSION_BLOCKED",
                    "The application cannot be submitted yet", Map.of("blockers", blockers));
        }
        Instant now = Instant.now();
        a.setApplicationNumber(sequences.nextApplicationNumber(exam.getCode()));
        a.setStatus(ApplicationStatus.SUBMITTED);
        a.setSubmittedAt(now);
        a.setUpdatedAt(now);
        audit.record("APPLICATION_SUBMITTED", "APPLICATION", a.getId(),
                "applicationNumber=" + a.getApplicationNumber() + " neid=" + c.getNeid());
        Map<String, String> vars = Map.of("name", c.getFullName(), "applicationNumber", a.getApplicationNumber(),
                "examName", exam.getName(), "submittedAt", now.toString(), "neid", c.getNeid());
        notifications.notify(c.getId(), "EMAIL", "APPLICATION_SUBMITTED", c.getEmail(), vars);
        notifications.notify(c.getId(), "SMS", "APPLICATION_SUBMITTED", c.getMobile(), vars);
        return detail(c, a, exam);
    }

    // ---------------- admin: manual review ----------------

    @Transactional(readOnly = true)
    public List<ApplicationSummary> adminList(String status) {
        List<ExamApplication> list = status == null || status.isBlank()
                ? applications.findAllByOrderByUpdatedAtDesc()
                : applications.findByStatusOrderByUpdatedAtDesc(ApplicationStatus.valueOf(status));
        return list.stream().map(this::summary).toList();
    }

    @Transactional(readOnly = true)
    public ApplicationDetail adminGet(Long id) {
        ExamApplication a = applications.findById(id).orElseThrow(() -> ApiException.notFound("Application"));
        return detail(candidate(a.getCandidateId()), a, examConfig.requireExam(a.getExamId()));
    }

    @Transactional
    public ApplicationDetail review(Long id, ReviewRequest req, String reviewer) {
        ExamApplication a = applications.lockById(id).orElseThrow(() -> ApiException.notFound("Application"));
        EligibilityEvaluation ev = evaluations.findByApplicationIdAndIsCurrentTrue(id)
                .filter(e -> "PENDING".equals(e.getReviewStatus()))
                .orElseThrow(() -> ApiException.conflict("NOT_UNDER_REVIEW", "This application is not awaiting manual review"));
        boolean approve = "APPROVE".equals(req.decision());
        Instant now = Instant.now();
        ev.setReviewStatus(approve ? "APPROVED" : "REJECTED");
        ev.setReviewedBy(reviewer);
        ev.setReviewedAt(now);
        ev.setReviewNote(req.note());
        a.setStatus(approve ? ApplicationStatus.ELIGIBLE : ApplicationStatus.NOT_ELIGIBLE);
        a.setEligibilityStatus(approve ? "ELIGIBLE" : "NOT_ELIGIBLE");
        a.setUpdatedAt(now);
        audit.record(approve ? "MANUAL_REVIEW_APPROVED" : "MANUAL_REVIEW_REJECTED", "APPLICATION", id, req.note());
        CandidateProfile c = candidate(a.getCandidateId());
        Examination exam = examConfig.requireExam(a.getExamId());
        notifications.notify(c.getId(), "EMAIL", "APPLICATION_STATUS", c.getEmail(), Map.of("name", c.getFullName(),
                "examName", exam.getName(), "status", approve ? "ELIGIBLE (approved after review)" : "NOT ELIGIBLE",
                "note", "Officer's note: " + req.note()));
        return detail(c, a, exam);
    }

    @Transactional(readOnly = true)
    public List<ApplicationSummary> reviewQueue() {
        return evaluations.findByReviewStatusAndIsCurrentTrueOrderByEvaluatedAtAsc("PENDING").stream()
                .map(e -> applications.findById(e.getApplicationId()).orElse(null)).filter(Objects::nonNull)
                .map(this::summary).toList();
    }

    // ---------------- helpers ----------------

    private List<String> blockers(ExamApplication a, Examination exam) {
        List<String> b = new ArrayList<>();
        if (!exam.isApplicationWindowOpen(Instant.now())) b.add("The application window is closed");
        if (a.getDocumentsFetchedAt() == null) b.add("Documents have not been retrieved from DigiLocker");
        if (a.getStatus() != ApplicationStatus.ELIGIBLE) b.add("Eligibility has not been established (status: " + a.getStatus() + ")");
        if (!a.isPreferencesSaved() || a.getCityPreferences().isEmpty()) b.add("Examination city preferences are not saved");
        Set<Long> activeCities = exam.getCities().stream().filter(ExamCity::isActive).map(ExamCity::getId).collect(Collectors.toSet());
        if (a.getCityPreferences().stream().anyMatch(p -> !activeCities.contains(p.getExamCityId())))
            b.add("A selected city is no longer offered; update your preferences");
        if (exam.hasPapers()) {
            Set<String> activePapers = exam.getPapers().stream().filter(ExamPaper::isActive).map(ExamPaper::getCode).collect(Collectors.toSet());
            if (a.getPapers().isEmpty()) b.add("No paper / subject has been selected");
            else if (!activePapers.containsAll(a.paperCodes())) b.add("A selected paper is no longer offered; update your choice");
        }
        if (fees.findByApplicationIdAndIsCurrentTrue(a.getId()).isEmpty()) b.add("The fee has not been assessed");
        if (!a.getPaymentStatus().settled()) b.add("The fee has not been paid or waived (payment status: " + a.getPaymentStatus() + ")");
        return b;
    }

    private void assertEditable(ExamApplication a) {
        if (a.getStatus() == ApplicationStatus.SUBMITTED || a.getStatus() == ApplicationStatus.CANCELLED) {
            throw ApiException.conflict("APPLICATION_LOCKED", "This application can no longer be changed");
        }
        if (a.getPaymentStatus() == PaymentStatus.PAID || a.getPaymentStatus() == PaymentStatus.PENDING
                || a.getPaymentStatus() == PaymentStatus.WAIVED) {
            throw ApiException.conflict("APPLICATION_LOCKED", "Documents and eligibility are locked once the fee is paid");
        }
    }

    private static void requireEligible(ExamApplication a) {
        if (a.getStatus() != ApplicationStatus.ELIGIBLE) {
            throw ApiException.unprocessable("NOT_ELIGIBLE", a.getStatus() == ApplicationStatus.UNDER_REVIEW
                    ? "Your application is awaiting manual review"
                    : "You can continue only after eligibility is established");
        }
    }

    private ExamApplication owned(Long candidateId, Long id) {
        return applications.findByIdAndCandidateId(id, candidateId).orElseThrow(() -> ApiException.notFound("Application"));
    }

    private CandidateProfile candidate(Long id) {
        return candidates.findById(id).orElseThrow(() -> ApiException.notFound("Candidate"));
    }

    private ApplicationSummary summary(ExamApplication a) {
        Examination e = examConfig.requireExam(a.getExamId());
        return new ApplicationSummary(a.getId(), a.getApplicationNumber(), e.getId(), e.getCode(), e.getName(),
                e.getExamBody().getName(), a.getStatus().name(), a.getEligibilityStatus(), a.getPaymentStatus().name(),
                a.getCreatedAt(), a.getSubmittedAt(), nextStep(a));
    }

    private String nextStep(ExamApplication a) {
        return switch (a.getStatus()) {
            case DRAFT -> "FETCH_DOCUMENTS";
            case DOCUMENTS_FETCHED -> "CHECK_ELIGIBILITY";
            case UNDER_REVIEW -> "AWAIT_REVIEW";
            case NOT_ELIGIBLE, CANCELLED -> "NONE";
            case SUBMITTED -> "DONE";
            case ELIGIBLE -> {
                if (!a.isPreferencesSaved()) yield "SELECT_CITIES";
                Examination exam = examConfig.requireExam(a.getExamId());
                if (exam.hasPapers() && a.getPapers().isEmpty()) yield "SELECT_CITIES";
                Optional<FeeAssessment> f = fees.findByApplicationIdAndIsCurrentTrue(a.getId());
                if (f.isEmpty()) yield "REVIEW_FEE";
                if (!a.getPaymentStatus().settled()) yield f.get().getFinalFeePaise() == 0 ? "CONFIRM_WAIVER" : "PAY";
                yield "SUBMIT";
            }
        };
    }

    private ApplicationDetail detail(CandidateProfile c, ExamApplication a, Examination exam) {
        Instant now = Instant.now();
        ExamInfo info = new ExamInfo(exam.getId(), exam.getCode(), exam.getName(), exam.getExamBody().getName(),
                exam.getApplicationCloseAt(), exam.isApplicationWindowOpen(now),
                exam.getLanguages().stream().map(l -> l.getLanguage()).toList());

        List<EducationDocumentReference> docs = documents.findByCandidateIdOrderByDocTypeAsc(c.getId());
        Map<DocType, EducationDocumentReference> byType = new EnumMap<>(DocType.class);
        docs.forEach(d -> byType.put(d.getDocType(), d));
        List<RequiredDocumentStatus> required = exam.getRequiredDocuments().stream().map(r -> {
            EducationDocumentReference d = byType.get(r.getDocType());
            boolean applicable = r.isMandatory()
                    || (r.getDocType() == DocType.CATEGORY_CERTIFICATE && c.getCategory() != Category.GEN)
                    || (r.getDocType() == DocType.PWD_CERTIFICATE && c.isPwd())
                    || (r.getDocType() != DocType.CATEGORY_CERTIFICATE && r.getDocType() != DocType.PWD_CERTIFICATE);
            String status = d != null && a.getDocumentsFetchedAt() != null ? (d.isUsable() ? "VERIFIED" : "UNVERIFIABLE")
                    : !applicable ? "NOT_APPLICABLE"
                    : a.getDocumentsFetchedAt() == null ? "NOT_FETCHED"
                    : r.isMandatory() ? "MISSING" : "NOT_PROVIDED";
            return new RequiredDocumentStatus(r.getDocType().name(), r.getDocType().label(), r.isMandatory(), status);
        }).toList();

        EligibilityView eligibility = evaluations.findByApplicationIdAndIsCurrentTrue(a.getId()).map(e -> {
            Map<String, Object> stored = read(e.getResultsJson());
            List<RuleResult> results = mapper.convertValue(stored.get("results"), new TypeReference<>() {});
            List<String> reasons = mapper.convertValue(stored.get("reasons"), new TypeReference<>() {});
            return new EligibilityView(e.getOutcome(), e.getRuleVersionNo(), e.getEvaluatedAt(), results, reasons,
                    e.getReviewStatus(), e.getReviewNote(), e.getReviewedAt());
        }).orElse(null);

        Map<Long, ExamCity> cityById = exam.getCities().stream().collect(Collectors.toMap(ExamCity::getId, x -> x));
        List<PreferenceView> prefs = a.getCityPreferences().stream().map(p -> {
            ExamCity city = cityById.get(p.getExamCityId());
            return new PreferenceView(p.getPriority(), p.getExamCityId(), city == null ? "?" : city.getCityName(),
                    city == null ? "" : city.getStateName(), city != null && city.isActive());
        }).toList();
        List<CityOption> options = exam.getCities().stream().filter(ExamCity::isActive)
                .map(x -> new CityOption(x.getId(), x.getCityName(), x.getStateName())).toList();

        Map<String, ExamPaper> paperByCode = exam.getPapers().stream().collect(Collectors.toMap(ExamPaper::getCode, x -> x));
        PaperSelection papers = new PaperSelection(exam.hasPapers() ? exam.getMaxPapers() : 0, exam.isFeePerPaper(),
                exam.getPapers().stream().filter(ExamPaper::isActive).map(p -> new PaperOption(p.getCode(), p.getName(), p.getStream())).toList(),
                a.getPapers().stream().map(p -> {
                    ExamPaper ep = paperByCode.get(p.getPaperCode());
                    return new PaperChoiceView(p.getPriority(), p.getPaperCode(), ep == null ? p.getPaperCode() : ep.getName(), ep != null && ep.isActive());
                }).toList(),
                papersLocked(a));

        FeeView fee = fees.findByApplicationIdAndIsCurrentTrue(a.getId()).map(f -> {
            FeeCalculator.FeeResult r = mapper.convertValue(read(f.getBreakdownJson()), FeeCalculator.FeeResult.class);
            return new FeeView(f.getBaseFeePaise(), Money.rupees(f.getBaseFeePaise()), f.getDiscountPaise(),
                    Money.rupees(f.getDiscountPaise()), f.getFinalFeePaise(), Money.rupees(f.getFinalFeePaise()),
                    r.appliedRuleCode(), r.appliedRuleDescription(), r.matchedRules(), f.getAssessedAt(), f.getFinalFeePaise() == 0,
                    Math.max(1, r.papers()), r.papers() > 0 ? r.perPaperFeePaise() : f.getFinalFeePaise(),
                    Money.rupees(r.papers() > 0 ? r.perPaperFeePaise() : f.getFinalFeePaise()));
        }).orElse(null);

        return new ApplicationDetail(a.getId(), a.getApplicationNumber(), c.getNeid(), c.getFullName(), info,
                a.getStatus().name(), a.getEligibilityStatus(), a.getPaymentStatus().name(),
                a.getDeclaredQualification() == null ? null : a.getDeclaredQualification().name(), a.getExamLanguage(),
                a.getDocumentsFetchedAt(), a.getDocumentsFetchedAt() == null ? List.of() : docs.stream().map(DocumentView::of).toList(),
                required, eligibility, prefs, options, papers, fee, payments.ordersForApplication(a.getId()), a.getCreatedAt(),
                a.getSubmittedAt(), nextStep(a), a.getStatus() == ApplicationStatus.SUBMITTED ? List.of() : blockers(a, exam));
    }

    private String write(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> read(String json) {
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException gatewayError(GatewayException e) {
        return switch (e.getType()) {
            case TIMEOUT -> new ApiException(HttpStatus.GATEWAY_TIMEOUT, "PROVIDER_TIMEOUT",
                    "DigiLocker did not respond in time. Please try again.");
            case INVALID_REQUEST -> ApiException.badRequest("PROVIDER_REJECTED", "DigiLocker rejected the request. Please try again.");
            case NOT_FOUND -> ApiException.unprocessable("DIGILOCKER_ACCOUNT_NOT_FOUND", "No linked DigiLocker account was found.");
            default -> new ApiException(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR",
                    "DigiLocker is temporarily unavailable. Please try again later.");
        };
    }
}
