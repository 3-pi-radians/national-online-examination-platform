package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Refs;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.*;
import org.noep.sa2.vault.security.ExamConfigurationSource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Question-paper assembly (manual or blueprint-driven, with multiple equivalent sets), review and approval
 * (the creator never approves), freezing, and versioning. Once frozen, a version is immutable: its content is
 * readable only from the encrypted vault and any change needs a new version and a fresh review.
 */
@Service
@RequiredArgsConstructor
public class PaperService {

    private final PaperRepository papers;
    private final PaperVersionRepository versions;
    private final PaperSetRepository sets;
    private final PaperSectionRepository sections;
    private final PaperItemRepository items;
    private final PaperReviewRepository reviews;
    private final QuestionRepository questions;
    private final QuestionVersionRepository questionVersions;
    private final BlueprintVersionRepository blueprintVersions;
    private final BlueprintRepository blueprints;
    private final KeyCeremonyRepository ceremonies;
    private final VaultObjectRepository vaultObjects;
    private final BlueprintService blueprintService;
    private final ExamReferenceService exams;
    private final TranslationService translations;
    private final QuestionService questionService;
    private final QuestionTypes types;
    private final StaffContext ctx;
    private final AuditService audit;

    // ------------------------------------------------------------------ views

    public record SectionInput(String code, String title, String instructions, Integer attempt) {}

    public record CreateManualRequest(String examCode, String paperCode, String title, int durationMinutes, String instructions,
                                      int sets, List<SectionInput> sections) {}

    public record AutoRequest(Long blueprintVersionId, String title, Long seed) {}

    public record ItemRequest(String setLabel, String sectionCode, Long questionVersionId, BigDecimal marks, BigDecimal negativeMarks) {}

    public record ReviewRequest(String decision, String comment) {}

    public record ItemView(Long id, int position, Long questionVersionId, Long questionId, String questionCode, String subjectCode,
                           String topic, String questionType, String difficulty, BigDecimal marks, BigDecimal negativeMarks,
                           String stemPreview) {}

    public record SectionView(String code, String title, String instructions, Integer attempt, List<ItemView> items) {}

    public record SetView(String label, List<SectionView> sections, BigDecimal totalMarks, int questionCount) {}

    public record ReviewView(String action, String actor, String comment, Instant at) {}

    public record VersionView(Long id, int versionNo, String mode, Long blueprintVersionId, int durationMinutes, BigDecimal totalMarks,
                              String instructions, String status, String createdBy, Instant createdAt, String reviewer,
                              String approvedBy, Instant approvedAt, Instant frozenAt, String contentHash, Instant encryptedAt,
                              Instant releasedAt, List<SetView> sets, List<ReviewView> history, List<String> structureProblems,
                              boolean contentVisible) {}

    public record PaperSummary(Long id, String paperRef, String examCode, String examBodyCode, String paperCode, String title,
                               int latestVersionNo, String latestStatus, Long latestVersionId, String createdBy, Instant createdAt) {}

    public record PaperDetail(PaperSummary summary, List<VersionView> versions, Map<String, Boolean> actions) {}

    // ------------------------------------------------------------------ creation

    @Transactional
    public PaperDetail createManual(CreateManualRequest r) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        ExamReference ref = checkExamPaper(me, r.examCode(), r.paperCode());
        if (r.sets() < 1 || r.sets() > 6) throw ApiException.badRequest("INVALID_SETS", "Number of sets must be between 1 and 6");
        if (r.durationMinutes() < 15 || r.durationMinutes() > 600) throw ApiException.badRequest("INVALID_DURATION", "Duration must be 15–600 minutes");
        if (r.sections() == null || r.sections().isEmpty()) throw ApiException.badRequest("SECTIONS_REQUIRED", "Add at least one section");
        Set<String> codes = new HashSet<>();
        for (SectionInput s : r.sections()) {
            if (s.code() == null || !s.code().matches("[A-Z0-9]{1,5}") || !codes.add(s.code())) {
                throw ApiException.badRequest("INVALID_SECTION", "Section codes must be unique, 1–5 upper-case letters or digits");
            }
            if (StaffOnboardingService.blank(s.title())) throw ApiException.badRequest("INVALID_SECTION", "Every section needs a title");
            if (s.attempt() != null && s.attempt() < 1) throw ApiException.badRequest("INVALID_SECTION", "Attempt count must be positive");
        }
        Paper p = newPaper(ref, r.paperCode(), r.title(), me);
        PaperVersion v = newVersion(p, 1, PaperMode.MANUAL, null, r.durationMinutes(), r.instructions(), me);
        for (int i = 0; i < r.sets(); i++) {
            PaperSet set = newSet(v, BlueprintSpec.setLabel(i));
            int order = 0;
            for (SectionInput s : r.sections()) newSection(set, s.code(), s.title(), s.instructions(), s.attempt(), order++);
        }
        audit.record("PAPER_CREATED", "PAPER", p.getPaperRef(), "as=" + me.roleList() + " mode=MANUAL sets=" + r.sets());
        return detail(p, me);
    }

    @Transactional
    public PaperDetail autoAssemble(AutoRequest r) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        BlueprintVersion bv = blueprintVersions.findById(r.blueprintVersionId() == null ? -1L : r.blueprintVersionId())
                .orElseThrow(() -> ApiException.notFound("Blueprint version"));
        Blueprint b = blueprints.findById(bv.getBlueprintId()).orElseThrow();
        if (b.isTemplate()) throw ApiException.badRequest("TEMPLATE_BLUEPRINT", "Instantiate the template for an exam before generating papers");
        if (!bv.isValid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "BLUEPRINT_INVALID", "The blueprint version is not valid",
                    Map.of("errors", BlueprintService.problems(bv)));
        }
        ExamReference ref = checkExamPaper(me, b.getExamCode(), b.getPaperCode());
        BlueprintSpec spec = blueprintService.parse(VaultJson.read(bv.getSpecJson()));
        List<PaperAssembler.Candidate> pool = pool(spec);
        List<PaperAssembler.AssembledSet> assembled;
        try {
            assembled = PaperAssembler.assemble(spec, pool, r.seed() == null ? System.nanoTime() : r.seed());
        } catch (PaperAssembler.AssemblyException e) {
            audit.record("PAPER_ASSEMBLY_FAILED", "BLUEPRINT", b.getId(), "as=" + me.roleList() + " problems=" + e.problems().size());
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_QUESTIONS",
                    "The question bank does not contain enough eligible approved questions for this blueprint", Map.of("errors", e.problems()));
        }
        Paper p = newPaper(ref, b.getPaperCode(), r.title() == null ? b.getName() : r.title(), me);
        PaperVersion v = newVersion(p, 1, PaperMode.AUTO, bv.getId(), spec.durationMinutes(), spec.instructions(), me);
        for (PaperAssembler.AssembledSet as : assembled) {
            PaperSet set = newSet(v, as.label());
            int order = 0;
            for (PaperAssembler.AssembledSection sec : as.sections()) {
                PaperSection section = newSection(set, sec.spec().code(), sec.spec().title(), sec.spec().instructions(), sec.spec().attempt(), order++);
                int pos = 1;
                for (PaperAssembler.Candidate c : sec.questions()) {
                    addItem(section, pos++, c.versionId(), sec.spec().marksPerQuestion(),
                            sec.spec().negativeMarks() == null ? BigDecimal.ZERO : sec.spec().negativeMarks());
                }
            }
        }
        recomputeTotal(v);
        audit.record("PAPER_ASSEMBLED", "PAPER", p.getPaperRef(), "as=" + me.roleList() + " blueprintVersion=" + bv.getId() + " sets=" + assembled.size());
        return detail(p, me);
    }

    // ------------------------------------------------------------------ manual editing (DRAFT only)

    @Transactional
    public PaperDetail addQuestion(Long versionId, ItemRequest r) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        PaperVersion v = lockDraft(versionId, me);
        PaperSection section = section(v, r.setLabel(), r.sectionCode());
        QuestionVersion qv = questionVersions.findById(r.questionVersionId() == null ? -1L : r.questionVersionId())
                .orElseThrow(() -> ApiException.notFound("Question version"));
        Question q = questions.findById(qv.getQuestionId()).orElseThrow();
        if (qv.getStatus() != QuestionStatus.APPROVED || q.isArchived()) {
            throw ApiException.conflict("QUESTION_NOT_APPROVED", "Only approved, non-archived question versions can be used in a paper");
        }
        PaperSet set = sets.findById(section.getPaperSetId()).orElseThrow();
        for (PaperSection s : sections.findByPaperSetIdOrderBySortOrderAsc(set.getId())) {
            for (PaperItem it : items.findBySectionIdOrderByPositionAsc(s.getId())) {
                Long otherQ = questionVersions.findById(it.getQuestionVersionId()).map(QuestionVersion::getQuestionId).orElse(-1L);
                if (otherQ.equals(q.getId())) throw ApiException.conflict("DUPLICATE_QUESTION", "This question is already in set " + set.getSetLabel());
            }
        }
        BigDecimal marks = r.marks() == null ? qv.getMarks() : r.marks();
        BigDecimal neg = r.negativeMarks() == null ? qv.getNegativeMarks() : r.negativeMarks();
        if (marks.signum() <= 0 || neg.signum() < 0 || neg.compareTo(marks) > 0) throw ApiException.badRequest("INVALID_MARKS", "Invalid marks");
        if (neg.signum() > 0 && !types.handler(qv.getQuestionType()).objective()) {
            throw ApiException.badRequest("INVALID_MARKS", "Negative marking applies only to objective questions");
        }
        int pos = items.findBySectionIdOrderByPositionAsc(section.getId()).size() + 1;
        addItem(section, pos, qv.getId(), marks, neg);
        recomputeTotal(v);
        audit.record("PAPER_QUESTION_ADDED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " set=" + r.setLabel() + " question=" + q.getQuestionCode());
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    @Transactional
    public PaperDetail removeQuestion(Long versionId, Long itemId) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        PaperVersion v = lockDraft(versionId, me);
        PaperItem it = ownedItem(v, itemId);
        Long sectionId = it.getSectionId();
        items.delete(it);
        items.flush();
        renumber(sectionId, null, 0);
        recomputeTotal(v);
        audit.record("PAPER_QUESTION_REMOVED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " item=" + itemId);
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    @Transactional
    public PaperDetail moveQuestion(Long versionId, Long itemId, int direction) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        PaperVersion v = lockDraft(versionId, me);
        PaperItem it = ownedItem(v, itemId);
        renumber(it.getSectionId(), it.getId(), direction < 0 ? -1 : 1);
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    // ------------------------------------------------------------------ review workflow

    @Transactional
    public PaperDetail submit(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        PaperVersion v = lockInScope(versionId, me);
        if (!Objects.equals(v.getCreatedBy(), me.id())) throw ApiException.forbidden("Only the paper's creator can submit it for review");
        List<String> problems = structureProblems(v);
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PAPER_INCOMPLETE", "The paper is not ready for review", Map.of("errors", problems));
        }
        move(v, PaperStatus.SUBMITTED, me, "SUBMITTED", null);
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    @Transactional
    public PaperDetail claimReview(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_REVIEW);
        PaperVersion v = lockInScope(versionId, me);
        StaffContext.requireDifferent(v.getCreatedBy(), me, "review");
        if (v.getStatus() == PaperStatus.UNDER_REVIEW && Objects.equals(v.getReviewerId(), me.id())) {
            return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
        }
        if (v.getStatus() != PaperStatus.SUBMITTED) throw ApiException.conflict("NOT_CLAIMABLE", "This paper version is " + v.getStatus());
        v.setReviewerId(me.id());
        move(v, PaperStatus.UNDER_REVIEW, me, "REVIEW_STARTED", null);
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    @Transactional
    public PaperDetail review(Long versionId, ReviewRequest r) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_REVIEW);
        PaperVersion v = lockInScope(versionId, me);
        StaffContext.requireDifferent(v.getCreatedBy(), me, "approve");
        String d = r.decision() == null ? "" : r.decision();
        if ("COMMENT".equals(d)) {
            if (StaffOnboardingService.blank(r.comment())) throw ApiException.badRequest("COMMENT_REQUIRED", "A comment is required");
            review(v, me, "COMMENT", r.comment());
            return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
        }
        if (!Set.of("APPROVE", "REJECT").contains(d)) throw ApiException.badRequest("INVALID_DECISION", "Decision must be APPROVE, REJECT or COMMENT");
        if (v.getStatus() != PaperStatus.UNDER_REVIEW || !Objects.equals(v.getReviewerId(), me.id())) {
            throw ApiException.conflict("NOT_CLAIMED", "Claim the paper for review before deciding (status " + v.getStatus() + ")");
        }
        if ("REJECT".equals(d) && StaffOnboardingService.blank(r.comment())) throw ApiException.badRequest("COMMENT_REQUIRED", "A reason is required");
        if ("APPROVE".equals(d)) {
            List<String> problems = structureProblems(v);
            if (!problems.isEmpty()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PAPER_INCOMPLETE", "The paper fails validation", Map.of("errors", problems));
            v.setApprovedBy(me.id());
            v.setApprovedAt(Instant.now());
            move(v, PaperStatus.APPROVED, me, "APPROVED", r.comment());
        } else {
            move(v, PaperStatus.REJECTED, me, "REJECTED", r.comment());
        }
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    /** Creator re-opens a rejected version for revision. */
    @Transactional
    public PaperDetail reopen(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        PaperVersion v = lockInScope(versionId, me);
        if (!Objects.equals(v.getCreatedBy(), me.id())) throw ApiException.forbidden("Only the creator can revise this paper");
        if (v.getStatus() != PaperStatus.REJECTED) throw ApiException.conflict("INVALID_TRANSITION", "Only a rejected version can be revised");
        v.setReviewerId(null);
        move(v, PaperStatus.DRAFT, me, "REOPENED", null);
        return detail(papers.findById(v.getPaperId()).orElseThrow(), me);
    }

    /** Freezes an approved version: content hash fixed, content immutable from now on. */
    @Transactional
    public PaperDetail freeze(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        PaperVersion v = lockInScope(versionId, me);
        if (v.getStatus() != PaperStatus.APPROVED) throw ApiException.conflict("INVALID_TRANSITION", "Only an approved version can be frozen (status " + v.getStatus() + ")");
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        v.setContentHash(contentHash(p, v));
        v.setFrozenAt(Instant.now());
        Set<Long> used = new HashSet<>();
        for (PaperSet s : sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId())) {
            for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(s.getId())) {
                items.findBySectionIdOrderByPositionAsc(sec.getId()).forEach(it ->
                        used.add(questionVersions.findById(it.getQuestionVersionId()).orElseThrow().getQuestionId()));
            }
        }
        used.forEach(qid -> questions.findById(qid).ifPresent(q -> {
            q.setUsageCount(q.getUsageCount() + 1);
            questions.save(q);
        }));
        move(v, PaperStatus.FROZEN, me, "FROZEN", "content hash " + v.getContentHash());
        return detail(p, me);
    }

    /** Any change after review starts on a new version (copied from the latest); older open versions are superseded. */
    @Transactional
    public PaperDetail newVersion(Long paperId) {
        StaffContext.Me me = ctx.require(Permissions.PAPER_ASSEMBLE);
        Paper p = papers.findById(paperId).orElseThrow(() -> ApiException.notFound("Paper"));
        ctx.requireExamBody(me, p.getExamBodyCode());
        PaperVersion latest = versions.findByPaperIdOrderByVersionNoAsc(p.getId()).stream().reduce((a, b) -> b).orElseThrow();
        if (latest.getStatus() == PaperStatus.DRAFT) throw ApiException.conflict("DRAFT_EXISTS", "The latest version is still a draft; edit it instead");
        if (latest.getStatus() == PaperStatus.RELEASED) throw ApiException.conflict("PAPER_RELEASED", "A released paper cannot be changed");
        if (latest.getStatus() == PaperStatus.SUBMITTED || latest.getStatus() == PaperStatus.UNDER_REVIEW) {
            throw ApiException.conflict("IN_REVIEW", "Wait for the review decision before creating a new version");
        }
        PaperVersion v = newVersion(p, latest.getVersionNo() + 1, latest.getMode(), latest.getBlueprintVersionId(),
                latest.getDurationMinutes(), latest.getInstructions(), me);
        for (PaperSet s : sets.findByPaperVersionIdOrderBySetLabelAsc(latest.getId())) {
            PaperSet ns = newSet(v, s.getSetLabel());
            for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(s.getId())) {
                PaperSection nsec = newSection(ns, sec.getSectionCode(), sec.getTitle(), sec.getInstructions(), sec.getAttemptCount(), sec.getSortOrder());
                for (PaperItem it : items.findBySectionIdOrderByPositionAsc(sec.getId())) {
                    addItem(nsec, it.getPosition(), it.getQuestionVersionId(), it.getMarks(), it.getNegativeMarks());
                }
            }
        }
        recomputeTotal(v);
        if (PaperWorkflow.allowed(latest.getStatus(), PaperStatus.SUPERSEDED)) {
            ceremonies.findByPaperVersionIdOrderByIdDesc(latest.getId()).stream()
                    .filter(c -> c.getStatus() != CeremonyStatus.RELEASED && c.getStatus() != CeremonyStatus.CANCELLED)
                    .forEach(c -> { c.setStatus(CeremonyStatus.CANCELLED); ceremonies.save(c); });
            move(latest, PaperStatus.SUPERSEDED, me, "SUPERSEDED", "by version " + v.getVersionNo());
        }
        audit.record("PAPER_VERSION_CREATED", "PAPER", p.getPaperRef(), "as=" + me.roleList() + " version=" + v.getVersionNo());
        return detail(p, me);
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public PageView<PaperSummary> list(String status, String examCode, int page, int size) {
        StaffContext.Me me = ctx.current();
        if (!me.has(Permissions.PAPER_ASSEMBLE) && !me.has(Permissions.PAPER_REVIEW) && !me.has(Permissions.VAULT_MANAGE)) {
            throw ApiException.forbidden("Your role does not include question papers");
        }
        List<PaperSummary> rows = papers.findAllByOrderByIdDesc().stream()
                .filter(p -> me.examBodies().contains(p.getExamBodyCode()))
                .filter(p -> examCode == null || examCode.isBlank() || examCode.equals(p.getExamCode()))
                .map(this::summary)
                .filter(s -> status == null || status.isBlank() || status.equals(s.latestStatus()))
                .toList();
        return PageView.of(rows, page, size);
    }

    @Transactional(readOnly = true)
    public PaperDetail get(Long paperId) {
        StaffContext.Me me = ctx.current();
        Paper p = papers.findById(paperId).orElseThrow(() -> ApiException.notFound("Paper"));
        if (!me.examBodies().contains(p.getExamBodyCode())
                || !(me.has(Permissions.PAPER_ASSEMBLE) || me.has(Permissions.PAPER_REVIEW) || me.has(Permissions.VAULT_MANAGE))) {
            throw ApiException.forbidden("You are not authorised for this paper");
        }
        return detail(p, me);
    }

    /**
     * Preview of a not-yet-frozen version: the candidate paper, or with answers the answer key. Frozen and later
     * versions are readable only through the vault (decryption is audited).
     */
    @Transactional(readOnly = true)
    public JsonNode preview(Long versionId, String setLabel, boolean answers) {
        StaffContext.Me me = ctx.current();
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        if (!me.examBodies().contains(p.getExamBodyCode()) || !(me.has(Permissions.PAPER_ASSEMBLE) || me.has(Permissions.PAPER_REVIEW))) {
            throw ApiException.forbidden("You are not authorised to preview this paper");
        }
        if (PaperWorkflow.immutable(v.getStatus()) || v.getStatus() == PaperStatus.SUPERSEDED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SEALED", "Frozen papers can be read only from the secure vault");
        }
        PaperDocuments.SetContent content = content(p, v, setLabel);
        return answers ? PaperDocuments.answerKey(content, types) : PaperDocuments.questionPaper(content, types);
    }

    // ------------------------------------------------------------------ shared with the vault

    /** The plaintext documents of one set, built from the (frozen) structure. */
    PaperDocuments.SetContent content(Paper p, PaperVersion v, String setLabel) {
        PaperSet set = sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId()).stream().filter(s -> s.getSetLabel().equals(setLabel))
                .findFirst().orElseThrow(() -> ApiException.notFound("Set " + setLabel));
        List<PaperDocuments.Section> secs = new ArrayList<>();
        for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(set.getId())) {
            List<PaperDocuments.Item> its = new ArrayList<>();
            for (PaperItem it : items.findBySectionIdOrderByPositionAsc(sec.getId())) {
                QuestionVersion qv = questionVersions.findById(it.getQuestionVersionId()).orElseThrow();
                Question q = questions.findById(qv.getQuestionId()).orElseThrow();
                its.add(new PaperDocuments.Item(it.getPosition(), q.getQuestionCode(), qv.getQuestionType(), qv.getEvaluationMode(),
                        it.getMarks(), it.getNegativeMarks(), VaultJson.read(qv.getBodyJson()), translations.approvedTranslations(qv.getId())));
            }
            secs.add(new PaperDocuments.Section(sec.getSectionCode(), sec.getTitle(), sec.getInstructions(), sec.getAttemptCount(), its));
        }
        return new PaperDocuments.SetContent(p.getPaperRef(), v.getVersionNo(), p.getExamCode(), p.getPaperCode(), p.getTitle(),
                setLabel, v.getDurationMinutes(), v.getTotalMarks(), v.getInstructions(), secs);
    }

    String contentHash(Paper p, PaperVersion v) {
        ObjectNode all = VaultJson.CANONICAL.createObjectNode();
        for (PaperSet s : sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId())) {
            PaperDocuments.SetContent c = content(p, v, s.getSetLabel());
            all.set(s.getSetLabel() + ":paper", PaperDocuments.questionPaper(c, types));
            all.set(s.getSetLabel() + ":key", PaperDocuments.answerKey(c, types));
        }
        return VaultJson.hash(all);
    }

    List<String> setLabels(PaperVersion v) {
        return sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId()).stream().map(PaperSet::getSetLabel).toList();
    }

    void move(PaperVersion v, PaperStatus to, StaffContext.Me me, String action, String comment) {
        if (!PaperWorkflow.allowed(v.getStatus(), to)) {
            throw ApiException.conflict("INVALID_TRANSITION", "Cannot move a paper from " + v.getStatus() + " to " + to);
        }
        PaperStatus from = v.getStatus();
        v.setStatus(to);
        versions.save(v);
        review(v, me, action, comment);
        audit.record("PAPER_" + action, "PAPER_VERSION", v.getId(), "as=" + (me == null ? "SYSTEM" : me.roleList()) + " from=" + from + " to=" + to);
    }

    PaperVersion lockInScope(Long versionId, StaffContext.Me me) {
        PaperVersion v = versions.lockById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        ctx.requireExamBody(me, papers.findById(v.getPaperId()).orElseThrow().getExamBodyCode());
        return v;
    }

    // ------------------------------------------------------------------ helpers

    private List<PaperAssembler.Candidate> pool(BlueprintSpec spec) {
        Set<String> subjectCodes = new HashSet<>();
        spec.sections().forEach(s -> subjectCodes.add(s.subjectCode()));
        List<PaperAssembler.Candidate> pool = new ArrayList<>();
        for (Question q : questions.findBySubjectCodeInOrderByIdDesc(subjectCodes)) {
            if (q.getApprovedVersionNo() == null || q.isArchived()) continue;
            QuestionVersion v = questionVersions.findByQuestionIdAndVersionNo(q.getId(), q.getApprovedVersionNo()).orElseThrow();
            pool.add(new PaperAssembler.Candidate(v.getId(), q.getId(), q.getSubjectCode(), q.getTopic(), v.getQuestionType(),
                    v.getDifficulty(), q.getUsageCount()));
        }
        return pool;
    }

    /** Structural validation: every set complete and equivalent; blueprint constraints still met. */
    List<String> structureProblems(PaperVersion v) {
        List<String> e = new ArrayList<>();
        List<PaperSet> all = sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId());
        String reference = null;
        for (PaperSet s : all) {
            StringBuilder shape = new StringBuilder();
            for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(s.getId())) {
                List<PaperItem> its = items.findBySectionIdOrderByPositionAsc(sec.getId());
                if (its.isEmpty()) e.add("Set " + s.getSetLabel() + ", section " + sec.getSectionCode() + " has no questions");
                if (sec.getAttemptCount() != null && sec.getAttemptCount() > its.size()) {
                    e.add("Set " + s.getSetLabel() + ", section " + sec.getSectionCode() + " asks to attempt " + sec.getAttemptCount() + " of " + its.size());
                }
                if (sec.getAttemptCount() != null && its.stream().map(PaperItem::getMarks).distinct().count() > 1) {
                    e.add("Set " + s.getSetLabel() + ", section " + sec.getSectionCode() + " has optional questions with different marks");
                }
                BigDecimal marks = its.stream().map(PaperItem::getMarks).reduce(BigDecimal.ZERO, BigDecimal::add);
                shape.append(sec.getSectionCode()).append(':').append(its.size()).append(':').append(marks.stripTrailingZeros().toPlainString()).append(';');
            }
            if (reference == null) reference = shape.toString();
            else if (!reference.equals(shape.toString())) e.add("Set " + s.getSetLabel() + " is not equivalent to set " + all.get(0).getSetLabel()
                    + " (sections, question counts and marks must match)");
        }
        if (v.getBlueprintVersionId() != null) {
            BlueprintVersion bv = blueprintVersions.findById(v.getBlueprintVersionId()).orElseThrow();
            BlueprintSpec spec = blueprintService.parse(VaultJson.read(bv.getSpecJson()));
            for (PaperSet s : all) {
                for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(s.getId())) {
                    spec.sections().stream().filter(x -> x.code().equals(sec.getSectionCode())).findFirst().ifPresent(bs -> {
                        List<PaperItem> its = items.findBySectionIdOrderByPositionAsc(sec.getId());
                        if (its.size() != bs.count()) e.add("Set " + s.getSetLabel() + ", section " + bs.code() + ": blueprint requires " + bs.count() + " questions, found " + its.size());
                        if (bs.difficulty() != null && !bs.difficulty().isEmpty()) {
                            Map<Difficulty, Long> got = new EnumMap<>(Difficulty.class);
                            its.forEach(it -> got.merge(questionVersions.findById(it.getQuestionVersionId()).orElseThrow().getDifficulty(), 1L, Long::sum));
                            bs.difficulty().forEach((d, n) -> {
                                if (got.getOrDefault(d, 0L) != n.longValue()) e.add("Set " + s.getSetLabel() + ", section " + bs.code()
                                        + ": blueprint requires " + n + " " + d + " questions, found " + got.getOrDefault(d, 0L));
                            });
                        }
                    });
                }
            }
        }
        return e;
    }

    private ExamReference checkExamPaper(StaffContext.Me me, String examCode, String paperCode) {
        ExamReference ref = exams.require(examCode);
        ctx.requireExamBody(me, ref.getExamBodyCode());
        ExamConfigurationSource.ExamConfiguration c = exams.configuration(ref);
        if (paperCode == null || c.papers().stream().noneMatch(p -> p.code().equals(paperCode))) {
            throw ApiException.badRequest("UNKNOWN_PAPER", "Paper " + paperCode + " is not defined for " + examCode + " in SA1");
        }
        return ref;
    }

    private Paper newPaper(ExamReference ref, String paperCode, String title, StaffContext.Me me) {
        Paper p = new Paper();
        p.setPaperRef(Refs.prefixed("PPR", 8));
        p.setExamCode(ref.getExamCode());
        p.setExamBodyCode(ref.getExamBodyCode());
        p.setPaperCode(paperCode);
        p.setTitle(StaffOnboardingService.blank(title) ? ref.getExamName() + " – " + paperCode : StaffOnboardingService.trim(title, 200));
        p.setCreatedBy(me.id());
        p.setCreatedAt(Instant.now());
        p.setLatestVersionNo(1);
        return papers.save(p);
    }

    private PaperVersion newVersion(Paper p, int no, PaperMode mode, Long blueprintVersionId, int duration, String instructions, StaffContext.Me me) {
        PaperVersion v = new PaperVersion();
        v.setPaperId(p.getId());
        v.setVersionNo(no);
        v.setMode(mode);
        v.setBlueprintVersionId(blueprintVersionId);
        v.setDurationMinutes(duration);
        v.setTotalMarks(BigDecimal.ZERO);
        v.setInstructions(StaffOnboardingService.trim(instructions, 2000));
        v.setStatus(PaperStatus.DRAFT);
        v.setCreatedBy(me.id());
        v.setCreatedAt(Instant.now());
        p.setLatestVersionNo(no);
        papers.save(p);
        return versions.save(v);
    }

    private PaperSet newSet(PaperVersion v, String label) {
        PaperSet s = new PaperSet();
        s.setPaperVersionId(v.getId());
        s.setSetLabel(label);
        return sets.save(s);
    }

    private PaperSection newSection(PaperSet set, String code, String title, String instructions, Integer attempt, int order) {
        PaperSection s = new PaperSection();
        s.setPaperSetId(set.getId());
        s.setSectionCode(code);
        s.setTitle(StaffOnboardingService.trim(title, 150));
        s.setInstructions(StaffOnboardingService.trim(instructions, 1000));
        s.setAttemptCount(attempt);
        s.setSortOrder(order);
        return sections.save(s);
    }

    private void addItem(PaperSection section, int position, Long questionVersionId, BigDecimal marks, BigDecimal neg) {
        PaperItem it = new PaperItem();
        it.setSectionId(section.getId());
        it.setPosition(position);
        it.setQuestionVersionId(questionVersionId);
        it.setMarks(marks);
        it.setNegativeMarks(neg);
        items.save(it);
    }

    private void recomputeTotal(PaperVersion v) {
        BigDecimal total = BigDecimal.ZERO;
        List<PaperSet> all = sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId());
        if (!all.isEmpty()) {
            for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(all.get(0).getId())) {
                List<PaperItem> its = items.findBySectionIdOrderByPositionAsc(sec.getId());
                if (sec.getAttemptCount() != null && !its.isEmpty()) {
                    total = total.add(its.get(0).getMarks().multiply(BigDecimal.valueOf(Math.min(sec.getAttemptCount(), its.size()))));
                } else {
                    total = total.add(its.stream().map(PaperItem::getMarks).reduce(BigDecimal.ZERO, BigDecimal::add));
                }
            }
        }
        v.setTotalMarks(total);
        versions.save(v);
    }

    private void renumber(Long sectionId, Long movingItemId, int direction) {
        List<PaperItem> its = new ArrayList<>(items.findBySectionIdOrderByPositionAsc(sectionId));
        if (movingItemId != null) {
            int i = -1;
            for (int k = 0; k < its.size(); k++) if (its.get(k).getId().equals(movingItemId)) i = k;
            int j = i + direction;
            if (i >= 0 && j >= 0 && j < its.size()) Collections.swap(its, i, j);
        }
        // two passes avoid the (section, position) unique constraint while re-ordering
        for (int k = 0; k < its.size(); k++) its.get(k).setPosition(1000 + k);
        items.saveAllAndFlush(its);
        for (int k = 0; k < its.size(); k++) its.get(k).setPosition(k + 1);
        items.saveAllAndFlush(its);
    }

    private PaperVersion lockDraft(Long versionId, StaffContext.Me me) {
        PaperVersion v = lockInScope(versionId, me);
        if (!PaperWorkflow.contentEditable(v.getStatus())) {
            throw ApiException.conflict("PAPER_LOCKED", "Paper version " + v.getVersionNo() + " is " + v.getStatus() + " and cannot be edited");
        }
        return v;
    }

    private PaperSection section(PaperVersion v, String setLabel, String sectionCode) {
        PaperSet set = sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId()).stream().filter(s -> s.getSetLabel().equals(setLabel))
                .findFirst().orElseThrow(() -> ApiException.notFound("Set " + setLabel));
        return sections.findByPaperSetIdOrderBySortOrderAsc(set.getId()).stream().filter(s -> s.getSectionCode().equals(sectionCode))
                .findFirst().orElseThrow(() -> ApiException.notFound("Section " + sectionCode));
    }

    private PaperItem ownedItem(PaperVersion v, Long itemId) {
        PaperItem it = items.findById(itemId).orElseThrow(() -> ApiException.notFound("Paper question"));
        PaperSection sec = sections.findById(it.getSectionId()).orElseThrow();
        PaperSet set = sets.findById(sec.getPaperSetId()).orElseThrow();
        if (!set.getPaperVersionId().equals(v.getId())) throw ApiException.notFound("Paper question");
        return it;
    }

    private void review(PaperVersion v, StaffContext.Me me, String action, String comment) {
        PaperReview r = new PaperReview();
        r.setPaperVersionId(v.getId());
        r.setActorId(me == null ? v.getCreatedBy() : me.id());
        r.setAction(action);
        r.setComment(StaffOnboardingService.trim(comment, 2000));
        r.setRecordedAt(Instant.now());
        reviews.save(r);
    }

    private PaperSummary summary(Paper p) {
        PaperVersion latest = versions.findByPaperIdOrderByVersionNoAsc(p.getId()).stream().reduce((a, b) -> b).orElseThrow();
        return new PaperSummary(p.getId(), p.getPaperRef(), p.getExamCode(), p.getExamBodyCode(), p.getPaperCode(), p.getTitle(),
                latest.getVersionNo(), latest.getStatus().name(), latest.getId(), questionService.name(new HashMap<>(), p.getCreatedBy()), p.getCreatedAt());
    }

    PaperDetail detail(Paper p, StaffContext.Me me) {
        Map<Long, String> names = new HashMap<>();
        List<VersionView> vs = new ArrayList<>();
        PaperVersion latest = null;
        for (PaperVersion v : versions.findByPaperIdOrderByVersionNoAsc(p.getId())) {
            latest = v;
            boolean visible = !PaperWorkflow.immutable(v.getStatus()) && v.getStatus() != PaperStatus.SUPERSEDED;
            List<SetView> setViews = new ArrayList<>();
            for (PaperSet s : sets.findByPaperVersionIdOrderBySetLabelAsc(v.getId())) {
                List<SectionView> secs = new ArrayList<>();
                BigDecimal total = BigDecimal.ZERO;
                int count = 0;
                for (PaperSection sec : sections.findByPaperSetIdOrderBySortOrderAsc(s.getId())) {
                    List<ItemView> its = new ArrayList<>();
                    for (PaperItem it : items.findBySectionIdOrderByPositionAsc(sec.getId())) {
                        count++;
                        total = total.add(it.getMarks());
                        if (!visible) continue; // sealed versions: structure only, no content
                        QuestionVersion qv = questionVersions.findById(it.getQuestionVersionId()).orElseThrow();
                        Question q = questions.findById(qv.getQuestionId()).orElseThrow();
                        QuestionService.QuestionSummary qs = questionService.summary(q, qv);
                        its.add(new ItemView(it.getId(), it.getPosition(), qv.getId(), q.getId(), q.getQuestionCode(), q.getSubjectCode(),
                                q.getTopic(), qv.getQuestionType().name(), qv.getDifficulty().name(), it.getMarks(), it.getNegativeMarks(), qs.stemPreview()));
                    }
                    secs.add(new SectionView(sec.getSectionCode(), sec.getTitle(), sec.getInstructions(), sec.getAttemptCount(), its));
                }
                setViews.add(new SetView(s.getSetLabel(), secs, total, count));
            }
            vs.add(new VersionView(v.getId(), v.getVersionNo(), v.getMode().name(), v.getBlueprintVersionId(), v.getDurationMinutes(),
                    v.getTotalMarks(), v.getInstructions(), v.getStatus().name(), questionService.name(names, v.getCreatedBy()), v.getCreatedAt(),
                    questionService.name(names, v.getReviewerId()), questionService.name(names, v.getApprovedBy()), v.getApprovedAt(),
                    v.getFrozenAt(), v.getContentHash(), v.getEncryptedAt(), v.getReleasedAt(), setViews,
                    reviews.findByPaperVersionIdOrderByIdAsc(v.getId()).stream().map(r -> new ReviewView(r.getAction(),
                            questionService.name(names, r.getActorId()), r.getComment(), r.getRecordedAt())).toList(),
                    v.getStatus() == PaperStatus.DRAFT ? structureProblems(v) : List.of(), visible));
        }
        Map<String, Boolean> actions = new LinkedHashMap<>();
        if (latest != null) {
            boolean creator = Objects.equals(latest.getCreatedBy(), me.id());
            actions.put("edit", me.has(Permissions.PAPER_ASSEMBLE) && latest.getStatus() == PaperStatus.DRAFT);
            actions.put("submit", creator && me.has(Permissions.PAPER_ASSEMBLE) && latest.getStatus() == PaperStatus.DRAFT);
            actions.put("claimReview", !creator && me.has(Permissions.PAPER_REVIEW) && latest.getStatus() == PaperStatus.SUBMITTED);
            actions.put("decide", !creator && me.has(Permissions.PAPER_REVIEW) && latest.getStatus() == PaperStatus.UNDER_REVIEW
                    && Objects.equals(latest.getReviewerId(), me.id()));
            actions.put("reopen", creator && latest.getStatus() == PaperStatus.REJECTED);
            actions.put("freeze", me.has(Permissions.VAULT_MANAGE) && latest.getStatus() == PaperStatus.APPROVED);
            actions.put("seal", me.has(Permissions.VAULT_MANAGE) && latest.getStatus() == PaperStatus.FROZEN);
            actions.put("schedule", me.has(Permissions.RELEASE_MANAGE) && latest.getStatus() == PaperStatus.ENCRYPTED);
            actions.put("newVersion", me.has(Permissions.PAPER_ASSEMBLE) && Set.of(PaperStatus.REJECTED, PaperStatus.APPROVED,
                    PaperStatus.FROZEN, PaperStatus.ENCRYPTED, PaperStatus.SCHEDULED).contains(latest.getStatus()));
            actions.put("readVault", me.has(Permissions.VAULT_MANAGE) && !vaultObjects.findByPaperVersionIdOrderByObjectTypeAscSetLabelAscRevisionNoAsc(latest.getId()).isEmpty());
        }
        return new PaperDetail(summary(p), vs, actions);
    }
}
