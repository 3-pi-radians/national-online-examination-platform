package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Refs;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.domain.QuestionTypes;
import org.noep.sa2.vault.security.VaultProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Question bank: authoring, drafts, submission, versioning and archiving. An approved version is never edited:
 * changes create a new version that goes through moderation again. Only approved setters authorised for the
 * question's subject can author it.
 */
@Service
@RequiredArgsConstructor
public class QuestionService {

    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final QuestionAttachmentRepository attachments;
    private final QuestionTranslationRepository translations;
    private final ModerationRecordRepository moderation;
    private final SubjectRepository subjects;
    private final StaffRepository staff;
    private final QuestionTypes types;
    private final StaffContext ctx;
    private final AuditService audit;
    private final VaultProperties props;

    // ------------------------------------------------------------------ views

    public record VersionInput(String questionType, String difficulty, BigDecimal marks, BigDecimal negativeMarks,
                               String language, String tags, Integer estSeconds, String evaluationMode, JsonNode body) {}

    public record CreateRequest(String subjectCode, String topic, String subtopic, VersionInput version) {}

    public record VersionView(Long id, int versionNo, String questionType, String difficulty, BigDecimal marks,
                              BigDecimal negativeMarks, String language, String tags, int estSeconds, String evaluationMode,
                              JsonNode body, String contentHash, String status, String createdBy, Instant createdAt,
                              Instant submittedAt, String moderator, Instant decidedAt, List<AttachmentView> attachments) {}

    public record AttachmentView(Long id, String fileName, String contentType, int sizeBytes, String sha256) {}

    public record ModerationView(String decision, String actor, String comment, String checklist, Instant at) {}

    public record TranslationView(Long id, Long questionVersionId, String language, int revisionNo, JsonNode body,
                                  String status, String translator, Instant createdAt, String reviewer, Instant decidedAt) {}

    public record QuestionSummary(Long id, String questionCode, String subjectCode, String topic, String subtopic,
                                  String questionType, String difficulty, BigDecimal marks, int latestVersionNo,
                                  Integer approvedVersionNo, String latestStatus, boolean archived, int usageCount,
                                  String createdBy, Instant createdAt, String stemPreview) {}

    public record QuestionDetail(QuestionSummary summary, List<VersionView> versions, List<ModerationView> moderation,
                                 List<TranslationView> translations, boolean canEdit, boolean canSubmit, boolean canRevise) {}

    public record Attachment(String fileName, String contentType, byte[] content) {}

    // ------------------------------------------------------------------ authoring

    @Transactional
    public QuestionDetail create(CreateRequest r) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_AUTHOR);
        if (r.subjectCode() == null || subjects.findByCode(r.subjectCode()).isEmpty()) throw ApiException.badRequest("UNKNOWN_SUBJECT", "Unknown subject");
        ctx.requireSubject(me, r.subjectCode());
        if (StaffOnboardingService.blank(r.topic())) throw ApiException.badRequest("TOPIC_REQUIRED", "Topic is required");
        Instant now = Instant.now();
        Question q = new Question();
        q.setQuestionCode(Refs.prefixed("Q", 9));
        q.setSubjectCode(r.subjectCode());
        q.setTopic(StaffOnboardingService.trim(r.topic(), 120));
        q.setSubtopic(StaffOnboardingService.trim(r.subtopic(), 120));
        q.setCreatedBy(me.id());
        q.setCreatedAt(now);
        q.setLatestVersionNo(1);
        q = questions.save(q);
        QuestionVersion v = newVersion(q, 1, r.version(), me);
        audit.record("QUESTION_CREATED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " type=" + v.getQuestionType() + " subject=" + q.getSubjectCode());
        return detail(q, me);
    }

    /** Edits the latest version while it is a draft (or returned for changes); only its author may edit. */
    @Transactional
    public QuestionDetail updateDraft(Long questionId, VersionInput in) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_AUTHOR);
        Question q = lockOwned(questionId, me);
        QuestionVersion v = latest(q);
        if (v.getStatus() != QuestionStatus.DRAFT && v.getStatus() != QuestionStatus.REJECTED) {
            throw ApiException.conflict("VERSION_LOCKED", "Version " + v.getVersionNo() + " is " + v.getStatus()
                    + " and cannot be edited; create a new version instead");
        }
        if (!Objects.equals(v.getCreatedBy(), me.id())) throw ApiException.forbidden("Only the author of this draft can edit it");
        fill(v, in);
        v.setStatus(QuestionStatus.DRAFT);
        versions.save(v);
        audit.record("QUESTION_DRAFT_UPDATED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " version=" + v.getVersionNo());
        return detail(q, me);
    }

    @Transactional
    public QuestionDetail submit(Long questionId) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_AUTHOR);
        Question q = lockOwned(questionId, me);
        QuestionVersion v = latest(q);
        if (v.getStatus() != QuestionStatus.DRAFT) throw ApiException.conflict("INVALID_TRANSITION", "Only a draft can be submitted (status " + v.getStatus() + ")");
        if (!Objects.equals(v.getCreatedBy(), me.id())) throw ApiException.forbidden("Only the author can submit this draft");
        v.setStatus(QuestionStatus.SUBMITTED);
        v.setSubmittedAt(Instant.now());
        v.setModeratorId(null);
        versions.save(v);
        record("QUESTION_VERSION", v.getId(), me, "SUBMIT", null, null);
        audit.record("QUESTION_SUBMITTED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " version=" + v.getVersionNo());
        return detail(q, me);
    }

    /** New version of an approved question (the approved version stays in use until the new one is approved). */
    @Transactional
    public QuestionDetail revise(Long questionId, VersionInput in) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_AUTHOR);
        Question q = questions.lockById(questionId).orElseThrow(() -> ApiException.notFound("Question"));
        ctx.requireSubject(me, q.getSubjectCode());
        if (q.isArchived()) throw ApiException.conflict("QUESTION_ARCHIVED", "Archived questions cannot be revised");
        QuestionVersion v = latest(q);
        if (v.getStatus() != QuestionStatus.APPROVED) {
            throw ApiException.conflict("REVISION_NOT_ALLOWED", "A new version can be created only from an approved version (latest is " + v.getStatus() + ")");
        }
        int no = q.getLatestVersionNo() + 1;
        q.setLatestVersionNo(no);
        newVersion(q, no, in, me);
        questions.save(q);
        audit.record("QUESTION_VERSION_CREATED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " version=" + no);
        return detail(q, me);
    }

    @Transactional
    public QuestionDetail archive(Long questionId, String reason) {
        StaffContext.Me me = ctx.current();
        Question q = questions.lockById(questionId).orElseThrow(() -> ApiException.notFound("Question"));
        boolean author = Objects.equals(q.getCreatedBy(), me.id()) && me.has(Permissions.QUESTION_AUTHOR);
        boolean moderator = me.has(Permissions.QUESTION_MODERATE) && me.subjects().contains(q.getSubjectCode());
        if (!author && !moderator) throw ApiException.forbidden("Only the author or a moderator of this subject can archive it");
        if (author) ctx.requireSubject(me, q.getSubjectCode());
        q.setArchived(true);
        QuestionVersion v = latest(q);
        if (v.getStatus() == QuestionStatus.DRAFT || v.getStatus() == QuestionStatus.REJECTED) {
            v.setStatus(QuestionStatus.ARCHIVED);
            versions.save(v);
        }
        questions.save(q);
        audit.record("QUESTION_ARCHIVED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " reason=" + reason);
        return detail(q, me);
    }

    @Transactional
    public QuestionDetail addAttachment(Long questionId, String fileName, String contentType, String base64) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_AUTHOR);
        Question q = lockOwned(questionId, me);
        QuestionVersion v = latest(q);
        if (v.getStatus() != QuestionStatus.DRAFT) throw ApiException.conflict("VERSION_LOCKED", "Attachments can be added only to a draft");
        if (!Set.of("image/png", "image/jpeg", "image/svg+xml", "application/pdf").contains(contentType)) {
            throw ApiException.badRequest("UNSUPPORTED_FILE", "Attach PNG, JPEG, SVG or PDF files");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64 == null ? "" : base64);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("UNREADABLE_FILE", "The file could not be read");
        }
        if (bytes.length == 0 || bytes.length > props.maxUploadBytes()) throw ApiException.badRequest("FILE_SIZE", "File is empty or too large");
        QuestionAttachment a = new QuestionAttachment();
        a.setQuestionVersionId(v.getId());
        a.setFileName(StaffOnboardingService.trim(fileName == null ? "attachment" : fileName, 200));
        a.setContentType(contentType);
        a.setSizeBytes(bytes.length);
        a.setSha256(VaultJson.sha256(bytes));
        a.setContent(bytes);
        a.setUploadedAt(Instant.now());
        attachments.save(a);
        audit.record("QUESTION_ATTACHMENT_ADDED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " file=" + a.getFileName());
        return detail(q, me);
    }

    @Transactional(readOnly = true)
    public Attachment attachment(Long questionId, Long attachmentId) {
        StaffContext.Me me = ctx.current();
        Question q = questions.findById(questionId).orElseThrow(() -> ApiException.notFound("Question"));
        requireRead(q, me);
        Set<Long> versionIds = new HashSet<>();
        versions.findByQuestionIdOrderByVersionNoAsc(q.getId()).forEach(v -> versionIds.add(v.getId()));
        QuestionAttachment a = attachments.findById(attachmentId).filter(x -> versionIds.contains(x.getQuestionVersionId()))
                .orElseThrow(() -> ApiException.notFound("Attachment"));
        return new Attachment(a.getFileName(), a.getContentType(), a.getContent());
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public PageView<QuestionSummary> list(String scope, String subject, String status, String type, String difficulty, String q,
                                          int page, int size) {
        StaffContext.Me me = ctx.current();
        List<Question> base;
        if ("mine".equals(scope)) {
            base = questions.findByCreatedByOrderByIdDesc(me.id());
        } else if (me.has(Permissions.PAPER_ASSEMBLE) && "approved".equals(scope)) {
            base = questions.findAll(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id"));
        } else {
            if (me.subjects().isEmpty()) return PageView.of(List.of(), page, size);
            base = questions.findBySubjectCodeInOrderByIdDesc(me.subjects());
        }
        boolean approvedOnly = "approved".equals(scope);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<QuestionSummary> rows = new ArrayList<>();
        for (Question question : base) {
            if (subject != null && !subject.isBlank() && !subject.equals(question.getSubjectCode())) continue;
            if (approvedOnly && (question.getApprovedVersionNo() == null || question.isArchived())) continue;
            QuestionVersion v = approvedOnly ? versions.findByQuestionIdAndVersionNo(question.getId(), question.getApprovedVersionNo()).orElseThrow()
                    : latest(question);
            if (status != null && !status.isBlank() && !status.equals(v.getStatus().name())) continue;
            if (type != null && !type.isBlank() && !type.equals(v.getQuestionType().name())) continue;
            if (difficulty != null && !difficulty.isBlank() && !difficulty.equals(v.getDifficulty().name())) continue;
            QuestionSummary s = summary(question, v);
            if (!needle.isEmpty() && !(s.questionCode() + " " + s.topic() + " " + s.stemPreview()).toLowerCase(Locale.ROOT).contains(needle)) continue;
            rows.add(s);
        }
        return PageView.of(rows, page, size);
    }

    @Transactional(readOnly = true)
    public QuestionDetail get(Long questionId) {
        StaffContext.Me me = ctx.current();
        Question q = questions.findById(questionId).orElseThrow(() -> ApiException.notFound("Question"));
        requireRead(q, me);
        return detail(q, me);
    }

    void requireRead(Question q, StaffContext.Me me) {
        if (me.staff().getStatus() != StaffStatus.APPROVED) throw new ApiException(HttpStatus.FORBIDDEN, "STAFF_NOT_APPROVED", "Your staff account is not approved");
        boolean subjectStaff = me.subjects().contains(q.getSubjectCode()) && (me.has(Permissions.QUESTION_AUTHOR)
                || me.has(Permissions.QUESTION_MODERATE) || me.has(Permissions.TRANSLATION_AUTHOR) || me.has(Permissions.TRANSLATION_REVIEW));
        boolean assembler = me.has(Permissions.PAPER_ASSEMBLE) && q.getApprovedVersionNo() != null;
        if (!subjectStaff && !assembler) throw new ApiException(HttpStatus.FORBIDDEN, "SUBJECT_NOT_AUTHORISED", "You are not authorised for this question");
    }

    QuestionDetail detail(Question q, StaffContext.Me me) {
        List<QuestionVersion> all = versions.findByQuestionIdOrderByVersionNoAsc(q.getId());
        boolean subjectStaff = me.subjects().contains(q.getSubjectCode());
        // assemblers outside the subject see approved versions only, never drafts
        List<QuestionVersion> visible = subjectStaff ? all : all.stream().filter(v -> v.getStatus() == QuestionStatus.APPROVED).toList();
        QuestionVersion latest = all.get(all.size() - 1);
        Map<Long, String> names = new HashMap<>();
        List<ModerationView> mod = new ArrayList<>();
        List<TranslationView> tr = new ArrayList<>();
        for (QuestionVersion v : visible) {
            moderation.findByTargetTypeAndTargetIdOrderByIdAsc("QUESTION_VERSION", v.getId()).forEach(m ->
                    mod.add(new ModerationView(m.getDecision() + " (v" + v.getVersionNo() + ")", name(names, m.getActorId()), m.getComment(), m.getChecklist(), m.getRecordedAt())));
            translations.findByQuestionVersionIdOrderByLanguageAscRevisionNoAsc(v.getId()).forEach(t -> tr.add(translationView(t, names)));
        }
        boolean author = Objects.equals(latest.getCreatedBy(), me.id()) && me.has(Permissions.QUESTION_AUTHOR) && subjectStaff;
        return new QuestionDetail(summary(q, latest), visible.stream().map(v -> versionView(v, names)).toList(), mod, tr,
                author && (latest.getStatus() == QuestionStatus.DRAFT || latest.getStatus() == QuestionStatus.REJECTED),
                author && latest.getStatus() == QuestionStatus.DRAFT,
                me.has(Permissions.QUESTION_AUTHOR) && subjectStaff && !q.isArchived() && latest.getStatus() == QuestionStatus.APPROVED);
    }

    TranslationView translationView(QuestionTranslation t, Map<Long, String> names) {
        return new TranslationView(t.getId(), t.getQuestionVersionId(), t.getLanguage(), t.getRevisionNo(), VaultJson.read(t.getBodyJson()),
                t.getStatus().name(), name(names, t.getTranslatorId()), t.getCreatedAt(), name(names, t.getReviewerId()), t.getDecidedAt());
    }

    QuestionSummary summary(Question q, QuestionVersion v) {
        JsonNode body = VaultJson.read(v.getBodyJson());
        String stem = body.hasNonNull("stem") ? body.get("stem").asText() : body.path("assertion").asText("");
        return new QuestionSummary(q.getId(), q.getQuestionCode(), q.getSubjectCode(), q.getTopic(), q.getSubtopic(),
                v.getQuestionType().name(), v.getDifficulty().name(), v.getMarks(), q.getLatestVersionNo(), q.getApprovedVersionNo(),
                v.getStatus().name(), q.isArchived(), q.getUsageCount(), name(new HashMap<>(), q.getCreatedBy()), q.getCreatedAt(),
                stem.length() > 140 ? stem.substring(0, 140) + "…" : stem);
    }

    VersionView versionView(QuestionVersion v, Map<Long, String> names) {
        return new VersionView(v.getId(), v.getVersionNo(), v.getQuestionType().name(), v.getDifficulty().name(), v.getMarks(),
                v.getNegativeMarks(), v.getLanguage(), v.getTags(), v.getEstSeconds(), v.getEvaluationMode().name(),
                VaultJson.read(v.getBodyJson()), v.getContentHash(), v.getStatus().name(), name(names, v.getCreatedBy()), v.getCreatedAt(),
                v.getSubmittedAt(), name(names, v.getModeratorId()), v.getDecidedAt(),
                attachments.findByQuestionVersionIdOrderByIdAsc(v.getId()).stream()
                        .map(a -> new AttachmentView(a.getId(), a.getFileName(), a.getContentType(), a.getSizeBytes(), a.getSha256())).toList());
    }

    String name(Map<Long, String> cache, Long staffId) {
        if (staffId == null) return null;
        return cache.computeIfAbsent(staffId, id -> staff.findById(id).map(s -> s.getFullName() + " (" + s.getStaffCode() + ")").orElse("#" + id));
    }

    // ------------------------------------------------------------------ helpers

    private QuestionVersion newVersion(Question q, int no, VersionInput in, StaffContext.Me me) {
        QuestionVersion v = new QuestionVersion();
        v.setQuestionId(q.getId());
        v.setVersionNo(no);
        v.setCreatedBy(me.id());
        v.setCreatedAt(Instant.now());
        v.setStatus(QuestionStatus.DRAFT);
        fill(v, in);
        return versions.save(v);
    }

    /** Validates and copies a version's content (type-specific validation by the question-type handler). */
    void fill(QuestionVersion v, VersionInput in) {
        if (in == null) throw ApiException.badRequest("VERSION_REQUIRED", "Question content is required");
        List<String> e = new ArrayList<>();
        QuestionType type = parse(QuestionType.class, in.questionType(), "question type", e);
        Difficulty difficulty = parse(Difficulty.class, in.difficulty(), "difficulty", e);
        BigDecimal marks = in.marks();
        BigDecimal neg = in.negativeMarks() == null ? BigDecimal.ZERO : in.negativeMarks();
        if (marks == null || marks.signum() <= 0 || marks.compareTo(BigDecimal.valueOf(100)) > 0) e.add("marks must be between 0 and 100");
        if (neg.signum() < 0 || (marks != null && neg.compareTo(marks) > 0)) e.add("negative marks must be between 0 and the marks");
        String language = in.language() == null || in.language().isBlank() ? "English" : in.language();
        if (!StaffOnboardingService.LANGUAGES.contains(language)) e.add("unknown language " + language);
        int est = in.estSeconds() == null ? 120 : in.estSeconds();
        if (est < 10 || est > 7200) e.add("estimated time must be between 10 seconds and 2 hours");
        EvaluationMode mode = null;
        if (type != null) {
            QuestionTypes.Handler h = types.handler(type);
            mode = in.evaluationMode() == null || in.evaluationMode().isBlank() ? h.allowedModes().iterator().next()
                    : parse(EvaluationMode.class, in.evaluationMode(), "evaluation mode", e);
            if (mode != null && !h.allowedModes().contains(mode)) e.add(type + " questions allow evaluation modes " + h.allowedModes());
            if (!h.objective() && neg.signum() > 0) e.add("negative marking applies only to objective questions");
            if (in.body() == null || !in.body().isObject()) e.add("question body is required");
            else e.addAll(h.validate(in.body(), marks == null ? 0 : marks.doubleValue()));
        }
        if (in.tags() != null && in.tags().length() > 300) e.add("tags must be at most 300 characters");
        if (!e.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "QUESTION_INVALID", "The question is not valid", Map.of("errors", e));
        v.setQuestionType(type);
        v.setDifficulty(difficulty);
        v.setMarks(marks);
        v.setNegativeMarks(neg);
        v.setLanguage(language);
        v.setTags(in.tags());
        v.setEstSeconds(est);
        v.setEvaluationMode(mode);
        v.setBodyJson(VaultJson.write(in.body()));
        v.setContentHash(VaultJson.hash(Map.of("type", type.name(), "body", in.body(), "marks", marks.toPlainString(),
                "negative", neg.toPlainString(), "difficulty", difficulty.name())));
    }

    private Question lockOwned(Long questionId, StaffContext.Me me) {
        Question q = questions.lockById(questionId).orElseThrow(() -> ApiException.notFound("Question"));
        ctx.requireSubject(me, q.getSubjectCode());
        if (q.isArchived()) throw ApiException.conflict("QUESTION_ARCHIVED", "This question is archived");
        return q;
    }

    QuestionVersion latest(Question q) {
        return versions.findByQuestionIdAndVersionNo(q.getId(), q.getLatestVersionNo()).orElseThrow();
    }

    void record(String type, Long targetId, StaffContext.Me me, String decision, String comment, String checklist) {
        ModerationRecord m = new ModerationRecord();
        m.setTargetType(type);
        m.setTargetId(targetId);
        m.setActorId(me.id());
        m.setDecision(decision);
        m.setComment(StaffOnboardingService.trim(comment, 2000));
        m.setChecklist(StaffOnboardingService.trim(checklist, 500));
        m.setRecordedAt(Instant.now());
        moderation.save(m);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String label, List<String> errors) {
        try {
            return Enum.valueOf(type, value);
        } catch (RuntimeException ex) {
            errors.add("unknown " + label + " " + value);
            return null;
        }
    }
}
