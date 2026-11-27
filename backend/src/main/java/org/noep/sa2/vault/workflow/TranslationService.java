package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.domain.QuestionTypes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Translations of approved question versions into the scheduled languages. Translators work only in subjects
 * and languages they are authorised for; a different moderator approves; answer keys of objective questions must
 * be identical to the original. Every revision is kept.
 */
@Service
@RequiredArgsConstructor
public class TranslationService {

    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final QuestionTranslationRepository translations;
    private final QuestionService questionService;
    private final QuestionTypes types;
    private final StaffContext ctx;
    private final AuditService audit;

    public record WorkItem(Long questionId, String questionCode, String subjectCode, String topic, Long questionVersionId,
                           int versionNo, String questionType, String sourceLanguage, Map<String, String> languageStatus) {}

    public record ReviewRequest(String decision, String comment) {}

    /** Approved questions in the translator's subjects with the status of each of their languages. */
    @Transactional(readOnly = true)
    public List<WorkItem> workList() {
        StaffContext.Me me = ctx.require(Permissions.TRANSLATION_AUTHOR);
        List<String> langs = myLanguages(me);
        List<WorkItem> out = new ArrayList<>();
        for (Question q : questions.findBySubjectCodeInOrderByIdDesc(me.subjects())) {
            if (q.getApprovedVersionNo() == null || q.isArchived()) continue;
            QuestionVersion v = versions.findByQuestionIdAndVersionNo(q.getId(), q.getApprovedVersionNo()).orElseThrow();
            Map<String, String> status = new LinkedHashMap<>();
            for (String l : langs) {
                if (l.equals(v.getLanguage())) continue;
                status.put(l, translations.findByQuestionVersionIdAndLanguageOrderByRevisionNoDesc(v.getId(), l).stream().findFirst()
                        .map(t -> t.getStatus().name()).orElse("NOT_STARTED"));
            }
            out.add(new WorkItem(q.getId(), q.getQuestionCode(), q.getSubjectCode(), q.getTopic(), v.getId(), v.getVersionNo(),
                    v.getQuestionType().name(), v.getLanguage(), status));
        }
        return out;
    }

    @Transactional
    public QuestionService.TranslationView save(Long questionVersionId, String language, JsonNode body) {
        StaffContext.Me me = ctx.require(Permissions.TRANSLATION_AUTHOR);
        QuestionVersion v = versions.findById(questionVersionId).orElseThrow(() -> ApiException.notFound("Question version"));
        Question q = questions.findById(v.getQuestionId()).orElseThrow();
        ctx.requireSubject(me, q.getSubjectCode());
        if (!myLanguages(me).contains(language)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "LANGUAGE_NOT_AUTHORISED", "You are not registered as knowing " + language);
        }
        if (v.getStatus() != QuestionStatus.APPROVED) throw ApiException.conflict("SOURCE_NOT_APPROVED", "Only approved question versions can be translated");
        if (language.equals(v.getLanguage())) throw ApiException.badRequest("SAME_LANGUAGE", "The question is already in " + language);
        validate(v, body);
        List<QuestionTranslation> existing = translations.findByQuestionVersionIdAndLanguageOrderByRevisionNoDesc(v.getId(), language);
        QuestionTranslation t;
        Instant now = Instant.now();
        if (!existing.isEmpty() && (existing.get(0).getStatus() == TranslationStatus.DRAFT || existing.get(0).getStatus() == TranslationStatus.REJECTED)) {
            t = existing.get(0);
            if (!Objects.equals(t.getTranslatorId(), me.id())) throw ApiException.forbidden("Another translator is working on this translation");
            t.setStatus(TranslationStatus.DRAFT);
        } else {
            if (!existing.isEmpty() && existing.get(0).getStatus() == TranslationStatus.SUBMITTED) {
                throw ApiException.conflict("TRANSLATION_IN_REVIEW", "The current translation is awaiting review");
            }
            t = new QuestionTranslation();
            t.setQuestionVersionId(v.getId());
            t.setLanguage(language);
            t.setRevisionNo(existing.isEmpty() ? 1 : existing.get(0).getRevisionNo() + 1);
            t.setTranslatorId(me.id());
            t.setCreatedAt(now);
            t.setStatus(TranslationStatus.DRAFT);
        }
        t.setBodyJson(VaultJson.write(body));
        t = translations.save(t);
        audit.record("TRANSLATION_SAVED", "QUESTION", q.getQuestionCode(), "as=" + me.roleList() + " language=" + language + " revision=" + t.getRevisionNo());
        return questionService.translationView(t, new HashMap<>());
    }

    @Transactional
    public QuestionService.TranslationView submit(Long translationId) {
        StaffContext.Me me = ctx.require(Permissions.TRANSLATION_AUTHOR);
        QuestionTranslation t = translations.findById(translationId).orElseThrow(() -> ApiException.notFound("Translation"));
        if (!Objects.equals(t.getTranslatorId(), me.id())) throw ApiException.forbidden("Only the translator can submit this translation");
        if (t.getStatus() != TranslationStatus.DRAFT) throw ApiException.conflict("INVALID_TRANSITION", "Only a draft translation can be submitted");
        t.setStatus(TranslationStatus.SUBMITTED);
        t.setSubmittedAt(Instant.now());
        translations.save(t);
        questionService.record("TRANSLATION", t.getId(), me, "SUBMIT", null, null);
        audit.record("TRANSLATION_SUBMITTED", "TRANSLATION", t.getId(), "as=" + me.roleList() + " language=" + t.getLanguage());
        return questionService.translationView(t, new HashMap<>());
    }

    @Transactional
    public QuestionService.TranslationView review(Long translationId, ReviewRequest r) {
        StaffContext.Me me = ctx.require(Permissions.TRANSLATION_REVIEW);
        QuestionTranslation t = translations.findById(translationId).orElseThrow(() -> ApiException.notFound("Translation"));
        QuestionVersion v = versions.findById(t.getQuestionVersionId()).orElseThrow();
        Question q = questions.findById(v.getQuestionId()).orElseThrow();
        ctx.requireSubject(me, q.getSubjectCode());
        StaffContext.requireDifferent(t.getTranslatorId(), me, "approve");
        if (t.getStatus() != TranslationStatus.SUBMITTED) throw ApiException.conflict("INVALID_TRANSITION", "Only a submitted translation can be reviewed");
        if (!Set.of("APPROVE", "REJECT").contains(r.decision())) throw ApiException.badRequest("INVALID_DECISION", "Decision must be APPROVE or REJECT");
        if ("REJECT".equals(r.decision()) && StaffOnboardingService.blank(r.comment())) throw ApiException.badRequest("COMMENT_REQUIRED", "A comment is required");
        if ("APPROVE".equals(r.decision())) {
            translations.findByQuestionVersionIdAndLanguageOrderByRevisionNoDesc(v.getId(), t.getLanguage()).stream()
                    .filter(o -> o.getStatus() == TranslationStatus.APPROVED).forEach(o -> {
                        o.setStatus(TranslationStatus.SUPERSEDED);
                        translations.save(o);
                    });
            t.setStatus(TranslationStatus.APPROVED);
        } else {
            t.setStatus(TranslationStatus.REJECTED);
        }
        t.setReviewerId(me.id());
        t.setDecidedAt(Instant.now());
        translations.save(t);
        questionService.record("TRANSLATION", t.getId(), me, r.decision(), r.comment(), null);
        audit.record("TRANSLATION_" + r.decision(), "TRANSLATION", t.getId(), "as=" + me.roleList() + " question=" + q.getQuestionCode() + " language=" + t.getLanguage());
        return questionService.translationView(t, new HashMap<>());
    }

    /** Approved translations of a question version, keyed by language (used when a paper is assembled). */
    @Transactional(readOnly = true)
    public Map<String, JsonNode> approvedTranslations(Long questionVersionId) {
        Map<String, JsonNode> out = new TreeMap<>();
        translations.findByQuestionVersionIdOrderByLanguageAscRevisionNoAsc(questionVersionId).stream()
                .filter(t -> t.getStatus() == TranslationStatus.APPROVED)
                .forEach(t -> out.put(t.getLanguage(), VaultJson.read(t.getBodyJson())));
        return out;
    }

    private void validate(QuestionVersion v, JsonNode body) {
        if (body == null || !body.isObject()) throw ApiException.badRequest("TRANSLATION_INVALID", "Translation content is required");
        QuestionTypes.Handler h = types.handler(v.getQuestionType());
        List<String> e = new ArrayList<>(h.validate(body, v.getMarks().doubleValue()));
        if (h.objective() && v.getQuestionType() != QuestionType.FILL_BLANK && e.isEmpty()) {
            JsonNode original = VaultJson.read(v.getBodyJson());
            if (!h.answerKey(original).equals(h.answerKey(body))) {
                e.add("the answer key of a translation must be identical to the original question");
            }
        }
        if (!e.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "TRANSLATION_INVALID", "The translation is not valid", Map.of("errors", e));
    }

    private static List<String> myLanguages(StaffContext.Me me) {
        String l = me.staff().getLanguages();
        return l == null ? List.of() : Arrays.stream(l.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
