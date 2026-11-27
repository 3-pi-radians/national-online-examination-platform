package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.security.StaffMessaging;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Maker-checker moderation of question versions: a moderator authorised for the subject (never the author)
 * claims a submitted version, reviews content, answer key, difficulty and marks, and approves, rejects or
 * requests changes. Decisions are appended to an immutable history.
 */
@Service
@RequiredArgsConstructor
public class ModerationService {

    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final QuestionTranslationRepository translations;
    private final QuestionService questionService;
    private final StaffContext ctx;
    private final StaffMessaging messaging;
    private final AuditService audit;

    public record QueueItem(String kind, Long id, Long questionId, String questionCode, String subjectCode, String topic,
                            String questionType, String difficulty, int versionNo, String language, String status,
                            String author, Instant submittedAt, String claimedBy) {}

    public record DecisionRequest(String decision, String comment, List<String> checklist) {}

    @Transactional(readOnly = true)
    public List<QueueItem> queue() {
        StaffContext.Me me = ctx.current();
        List<QueueItem> items = new ArrayList<>();
        Map<Long, String> names = new HashMap<>();
        if (me.has(Permissions.QUESTION_MODERATE)) {
            for (QuestionVersion v : versions.findByStatusInOrderBySubmittedAtAsc(List.of(QuestionStatus.SUBMITTED, QuestionStatus.UNDER_MODERATION))) {
                Question q = questions.findById(v.getQuestionId()).orElseThrow();
                if (!me.subjects().contains(q.getSubjectCode()) || Objects.equals(v.getCreatedBy(), me.id())) continue;
                if (v.getStatus() == QuestionStatus.UNDER_MODERATION && !Objects.equals(v.getModeratorId(), me.id())) continue;
                items.add(new QueueItem("QUESTION", v.getId(), q.getId(), q.getQuestionCode(), q.getSubjectCode(), q.getTopic(),
                        v.getQuestionType().name(), v.getDifficulty().name(), v.getVersionNo(), v.getLanguage(), v.getStatus().name(),
                        questionService.name(names, v.getCreatedBy()), v.getSubmittedAt(), questionService.name(names, v.getModeratorId())));
            }
        }
        if (me.has(Permissions.TRANSLATION_REVIEW)) {
            for (QuestionTranslation t : translations.findByStatusOrderBySubmittedAtAsc(TranslationStatus.SUBMITTED)) {
                QuestionVersion v = versions.findById(t.getQuestionVersionId()).orElseThrow();
                Question q = questions.findById(v.getQuestionId()).orElseThrow();
                if (!me.subjects().contains(q.getSubjectCode()) || Objects.equals(t.getTranslatorId(), me.id())) continue;
                items.add(new QueueItem("TRANSLATION", t.getId(), q.getId(), q.getQuestionCode(), q.getSubjectCode(), q.getTopic(),
                        v.getQuestionType().name(), v.getDifficulty().name(), v.getVersionNo(), t.getLanguage(), t.getStatus().name(),
                        questionService.name(names, t.getTranslatorId()), t.getSubmittedAt(), null));
            }
        }
        return items;
    }

    @Transactional
    public QuestionService.QuestionDetail claim(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_MODERATE);
        QuestionVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Question version"));
        Question q = questions.lockById(v.getQuestionId()).orElseThrow();
        ctx.requireSubject(me, q.getSubjectCode());
        StaffContext.requireDifferent(v.getCreatedBy(), me, "moderate");
        if (v.getStatus() == QuestionStatus.UNDER_MODERATION && Objects.equals(v.getModeratorId(), me.id())) return questionService.detail(q, me);
        if (v.getStatus() != QuestionStatus.SUBMITTED) {
            throw ApiException.conflict("NOT_CLAIMABLE", "This version is " + v.getStatus() + (v.getModeratorId() != null ? " (claimed by another moderator)" : ""));
        }
        v.setStatus(QuestionStatus.UNDER_MODERATION);
        v.setModeratorId(me.id());
        versions.save(v);
        questionService.record("QUESTION_VERSION", v.getId(), me, "CLAIM", null, null);
        audit.record("QUESTION_MODERATION_STARTED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " version=" + v.getVersionNo());
        return questionService.detail(q, me);
    }

    @Transactional
    public QuestionService.QuestionDetail decide(Long versionId, DecisionRequest r) {
        StaffContext.Me me = ctx.require(Permissions.QUESTION_MODERATE);
        QuestionVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Question version"));
        Question q = questions.lockById(v.getQuestionId()).orElseThrow();
        ctx.requireSubject(me, q.getSubjectCode());
        StaffContext.requireDifferent(v.getCreatedBy(), me, "approve or reject");
        String decision = r.decision() == null ? "" : r.decision();
        if (!Set.of("APPROVE", "REJECT", "REQUEST_CHANGES", "COMMENT").contains(decision)) {
            throw ApiException.badRequest("INVALID_DECISION", "Decision must be APPROVE, REJECT, REQUEST_CHANGES or COMMENT");
        }
        if (!"APPROVE".equals(decision) && StaffOnboardingService.blank(r.comment())) {
            throw ApiException.badRequest("COMMENT_REQUIRED", "A comment is required");
        }
        String checklist = r.checklist() == null ? null : String.join(",", r.checklist());
        if ("COMMENT".equals(decision)) {
            if (v.getStatus() != QuestionStatus.SUBMITTED && v.getStatus() != QuestionStatus.UNDER_MODERATION) {
                throw ApiException.conflict("INVALID_STATE", "Comments are possible only while a version is in moderation");
            }
            questionService.record("QUESTION_VERSION", v.getId(), me, "COMMENT", r.comment(), checklist);
            return questionService.detail(q, me);
        }
        if (v.getStatus() != QuestionStatus.UNDER_MODERATION || !Objects.equals(v.getModeratorId(), me.id())) {
            throw ApiException.conflict("NOT_CLAIMED", "Claim this version for moderation before deciding (status " + v.getStatus() + ")");
        }
        Instant now = Instant.now();
        if ("APPROVE".equals(decision)) {
            if (q.getApprovedVersionNo() != null) {
                versions.findByQuestionIdAndVersionNo(q.getId(), q.getApprovedVersionNo()).ifPresent(old -> {
                    old.setStatus(QuestionStatus.SUPERSEDED);
                    versions.save(old);
                });
            }
            v.setStatus(QuestionStatus.APPROVED);
            q.setApprovedVersionNo(v.getVersionNo());
            questions.save(q);
        } else {
            v.setStatus(QuestionStatus.REJECTED);
        }
        v.setDecidedAt(now);
        versions.save(v);
        questionService.record("QUESTION_VERSION", v.getId(), me, decision, r.comment(), checklist);
        messaging.send(v.getCreatedBy(), "EMAIL", "Question " + q.getQuestionCode() + " v" + v.getVersionNo() + ": " + decision,
                "Moderation decision " + decision + (r.comment() == null ? "" : ": " + r.comment()));
        audit.record("QUESTION_" + decision, "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " version=" + v.getVersionNo());
        return questionService.detail(q, me);
    }
}
