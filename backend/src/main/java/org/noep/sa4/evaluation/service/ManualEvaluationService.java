package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.noep.sa4.evaluation.data.*;
import org.noep.sa4.evaluation.domain.AnswerKeyDoc;
import org.noep.sa4.evaluation.domain.Scorer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Descriptive answers: assignment to evaluators within their examinations, blind marking against the model answer
 * and rubric, submission, moderation (approve or revise with a reason), and finalisation. After finalisation marks
 * change only through a moderator revision, which is recorded with its reason.
 */
@Service
@RequiredArgsConstructor
public class ManualEvaluationService {

    public static final String ASSIGNED = "ASSIGNED", SUBMITTED = "SUBMITTED", FINAL = "FINAL", REASSIGNED = "REASSIGNED";

    private final AssignmentRepository assignments;
    private final ManualMarkRepository marks;
    private final AnswerSheetRepository sheets;
    private final ItemRepository items;
    private final AnswerKeyRepository keys;
    private final ExamConfigRepository configs;
    private final EvaluationEngine engine;
    private final AdminDirectoryApi directory;
    private final EvalSupport support;

    public record ItemView(Long itemId, String questionKey, String sectionCode, String type, BigDecimal maxMarks, JsonNode question,
                           JsonNode answer, JsonNode modelAnswer, JsonNode rubric, BigDecimal marks, String comment, BigDecimal finalMarks) {}

    public record AssignmentView(Long id, String sheetRef, String examCode, String evaluator, String status, Instant assignedAt,
                                 Instant deadline, Instant submittedAt, String finalisedBy, int items, int marked, List<ItemView> detail) {}

    public record MarkInput(Long itemId, BigDecimal marks, String comment) {}

    public record Revision(Long itemId, BigDecimal marks, String reason) {}

    // ------------------------------------------------------------------ assignment

    public List<AdminDirectoryApi.StaffAccount> evaluatorsFor(String exam) {
        return directory.withAnyRole(List.of("EVALUATOR")).stream().filter(a -> a.active() && support.inScope(a.username(), exam)).toList();
    }

    @Transactional
    public AssignmentView assign(String sheetRef, String evaluator) {
        AnswerSheet sh = sheets.findBySheetRef(sheetRef).orElseThrow(() -> ApiException.notFound("Answer sheet"));
        sh = sheets.lockById(sh.getId()).orElseThrow();
        if (evaluatorsFor(sh.getExamCode()).stream().noneMatch(a -> a.username().equals(evaluator))) {
            throw ApiException.unprocessable("EVALUATOR_NOT_ELIGIBLE", evaluator + " is not an active evaluator for " + sh.getExamCode());
        }
        if (items.findBySheetIdOrderByIdAsc(sh.getId()).stream().noneMatch(i -> Scorer.PENDING.equals(i.getOutcome()))) {
            throw ApiException.conflict("NOTHING_TO_EVALUATE", "This sheet has no descriptive answers awaiting evaluation");
        }
        Optional<Assignment> cur = assignments.findByActiveKey(String.valueOf(sh.getId()));
        if (cur.isPresent()) {
            Assignment c = cur.get();
            if (!ASSIGNED.equals(c.getStatus())) throw ApiException.conflict("ALREADY_SUBMITTED", "The current evaluator has already submitted marks");
            if (c.getEvaluator().equals(evaluator)) return view(c, false);
            c.setStatus(REASSIGNED);
            c.setActiveKey(null);
            assignments.saveAndFlush(c);
            support.audit("EV_REASSIGNED", "ANSWER_SHEET", sheetRef, "from=" + c.getEvaluator() + " to=" + evaluator);
        }
        Assignment a = new Assignment();
        a.setSheetId(sh.getId());
        a.setEvaluator(evaluator);
        a.setStatus(ASSIGNED);
        a.setActiveKey(String.valueOf(sh.getId()));
        a.setAssignedBy(support.actor());
        a.setAssignedAt(Instant.now());
        a.setDeadline(configs.findById(sh.getExamCode()).map(ExamConfig::getEvaluationDeadline).orElse(null));
        assignments.saveAndFlush(a);
        support.audit("EV_ASSIGNED", "ANSWER_SHEET", sheetRef, "evaluator=" + evaluator);
        return view(a, false);
    }

    /** Spreads unassigned sheets of an examination over its evaluators, fewest open assignments first. */
    @Transactional
    public Map<String, Integer> autoAssign(String exam) {
        List<AdminDirectoryApi.StaffAccount> evs = evaluatorsFor(exam);
        if (evs.isEmpty()) throw ApiException.unprocessable("NO_EVALUATORS", "No active evaluator is assigned to " + exam);
        Map<String, Integer> load = new HashMap<>();
        evs.forEach(e -> load.put(e.username(), (int) assignments.findByEvaluatorOrderByAssignedAtDesc(e.username()).stream()
                .filter(x -> ASSIGNED.equals(x.getStatus())).count()));
        Map<String, Integer> given = new TreeMap<>();
        for (AnswerSheet sh : sheets.findByExamCodeOrderByIdAsc(exam)) {
            if (!EvaluationEngine.AWAITING_EVALUATION.equals(sh.getStatus())) continue;
            if (assignments.findByActiveKey(String.valueOf(sh.getId())).isPresent()) continue;
            String who = load.entrySet().stream().min(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey())).get().getKey();
            assign(sh.getSheetRef(), who);
            load.merge(who, 1, Integer::sum);
            given.merge(who, 1, Integer::sum);
        }
        return given;
    }

    // ------------------------------------------------------------------ evaluator

    @Transactional(readOnly = true)
    public List<AssignmentView> mine() {
        return assignments.findByEvaluatorOrderByAssignedAtDesc(support.actor()).stream()
                .filter(a -> !REASSIGNED.equals(a.getStatus())).map(a -> view(a, false)).toList();
    }

    @Transactional(readOnly = true)
    public AssignmentView open(Long id) {
        Assignment a = assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        if (!a.getEvaluator().equals(support.actor()) && !support.has("EVAL_MODERATE") && !support.has("EVAL_MANAGE")) throw ApiException.notFound("Assignment");
        return view(a, true);
    }

    @Transactional
    public AssignmentView save(Long id, List<MarkInput> in, boolean submit) {
        Assignment a = assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        if (!a.getEvaluator().equals(support.actor())) throw ApiException.notFound("Assignment");
        if (!ASSIGNED.equals(a.getStatus())) throw ApiException.conflict("ASSIGNMENT_CLOSED", "This assignment is " + a.getStatus().toLowerCase() + " and can no longer be changed");
        AnswerSheet sh = sheets.findById(a.getSheetId()).orElseThrow();
        if (!support.inScope(a.getEvaluator(), sh.getExamCode())) throw ApiException.forbidden("You are no longer assigned to " + sh.getExamCode());
        Map<Long, Item> pending = pendingItems(sh);
        for (MarkInput m : in == null ? List.<MarkInput>of() : in) {
            Item i = pending.get(m.itemId());
            if (i == null) throw ApiException.badRequest("UNKNOWN_ITEM", "That answer is not part of this assignment");
            if (m.marks() != null) checkMarks(m.marks(), i.getMaxMarks());
            ManualMark mm = marks.findByAssignmentIdAndItemId(id, i.getId()).orElseGet(ManualMark::new);
            mm.setAssignmentId(id);
            mm.setItemId(i.getId());
            mm.setMarks(m.marks());
            mm.setCommentText(m.comment() == null ? null : m.comment().substring(0, Math.min(1000, m.comment().length())));
            mm.setUpdatedAt(Instant.now());
            marks.save(mm);
        }
        if (submit) {
            Map<Long, ManualMark> saved = new HashMap<>();
            marks.findByAssignmentId(id).forEach(x -> saved.put(x.getItemId(), x));
            for (Item i : pending.values()) {
                if (saved.get(i.getId()) == null || saved.get(i.getId()).getMarks() == null) {
                    throw ApiException.unprocessable("MARKS_MISSING", "Enter marks for every answer before submitting");
                }
            }
            a.setStatus(SUBMITTED);
            a.setSubmittedAt(Instant.now());
            support.audit("EV_SUBMITTED", "ANSWER_SHEET", sh.getSheetRef(), "evaluator=" + a.getEvaluator());
            boolean moderate = configs.findById(sh.getExamCode()).map(ExamConfig::isModerationRequired).orElse(true);
            if (!moderate) finalise(a, sh, List.of(), "no moderation required");
        }
        return view(a, true);
    }

    // ------------------------------------------------------------------ moderation

    @Transactional(readOnly = true)
    public List<AssignmentView> moderationQueue() {
        return assignments.findByStatusOrderBySubmittedAtAsc(SUBMITTED).stream()
                .filter(a -> support.has("EVAL_MANAGE") || support.inScope(support.actor(), sheets.findById(a.getSheetId()).orElseThrow().getExamCode()))
                .map(a -> view(a, false)).toList();
    }

    /** Approves submitted marks, optionally revising some (each revision needs a reason), and finalises them. */
    @Transactional
    public AssignmentView moderate(Long id, List<Revision> revisions) {
        Assignment a = assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        AnswerSheet sh = sheets.findById(a.getSheetId()).orElseThrow();
        support.requireScope(sh.getExamCode());
        if (!SUBMITTED.equals(a.getStatus())) throw ApiException.conflict("NOT_SUBMITTED", "Only submitted evaluations can be moderated");
        if (a.getEvaluator().equals(support.actor())) throw ApiException.forbidden("You cannot moderate your own evaluation");
        finalise(a, sh, revisions == null ? List.of() : revisions, null);
        return view(a, true);
    }

    private void finalise(Assignment a, AnswerSheet sh, List<Revision> revisions, String note) {
        Map<Long, Item> byId = new HashMap<>();
        items.findBySheetIdOrderByIdAsc(sh.getId()).forEach(i -> byId.put(i.getId(), i));
        Map<Long, ManualMark> saved = new HashMap<>();
        marks.findByAssignmentId(a.getId()).forEach(x -> saved.put(x.getItemId(), x));
        Map<Long, Revision> rev = new HashMap<>();
        for (Revision r : revisions) {
            Item i = byId.get(r.itemId());
            if (i == null || !saved.containsKey(r.itemId())) throw ApiException.badRequest("UNKNOWN_ITEM", "That answer is not part of this evaluation");
            if (r.reason() == null || r.reason().isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "Give a reason for every changed mark");
            checkMarks(r.marks(), i.getMaxMarks());
            rev.put(r.itemId(), r);
        }
        for (ManualMark mm : saved.values()) {
            Item i = byId.get(mm.getItemId());
            BigDecimal before = i.getAwarded();
            i.setAwarded(mm.getMarks());
            i.setOutcome(Scorer.MARKED);
            engine.record(sh, i, before, mm.getMarks(), "EVALUATION", "evaluator " + a.getEvaluator());
            Revision r = rev.get(i.getId());
            if (r != null && r.marks().compareTo(mm.getMarks()) != 0) {
                i.setAwarded(r.marks());
                engine.record(sh, i, mm.getMarks(), r.marks(), "MODERATION", r.reason());
                support.audit("EV_MARKS_MODERATED", "ANSWER_SHEET", sh.getSheetRef(), i.getQuestionKey() + " " + mm.getMarks() + " -> " + r.marks() + " reason=" + r.reason());
            }
            items.save(i);
        }
        a.setStatus(FINAL);
        a.setActiveKey(null);
        a.setFinalisedBy(support.actor());
        a.setFinalisedAt(Instant.now());
        assignments.save(a);
        engine.rescore(sh);
        support.audit("EV_FINALISED", "ANSWER_SHEET", sh.getSheetRef(), "by=" + support.actor() + (note == null ? "" : " " + note)
                + " revisions=" + rev.size());
    }

    /** Post-finalisation correction of one question (e.g. after a grievance), moderators only, always with a reason. */
    @Transactional
    public void revise(String sheetRef, String questionKey, BigDecimal newMarks, String reason, String kind) {
        AnswerSheet sh = sheets.findBySheetRef(sheetRef).orElseThrow(() -> ApiException.notFound("Answer sheet"));
        support.requireScope(sh.getExamCode());
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
        Item i = items.findBySheetIdAndQuestionKey(sh.getId(), questionKey).orElseThrow(() -> ApiException.notFound("Question"));
        if (Scorer.PENDING.equals(i.getOutcome())) throw ApiException.conflict("NOT_EVALUATED", "This answer has not been evaluated yet");
        BigDecimal lower = i.getNegMarks() == null ? BigDecimal.ZERO : i.getNegMarks().negate();
        if (newMarks == null || newMarks.compareTo(lower) < 0 || newMarks.compareTo(i.getMaxMarks()) > 0) {
            throw ApiException.badRequest("INVALID_MARKS", "Marks must be between " + lower + " and " + i.getMaxMarks());
        }
        BigDecimal before = i.getAwarded();
        if (before != null && before.compareTo(newMarks) == 0) return;
        i.setAwarded(newMarks);
        if ("MANUAL".equals(i.getMode())) i.setOutcome(Scorer.MARKED);
        items.save(i);
        engine.record(sh, i, before, newMarks, kind, reason);
        engine.rescore(sh);
        support.audit("EV_MARKS_REVISED", "ANSWER_SHEET", sheetRef, questionKey + " " + before + " -> " + newMarks + " (" + kind + ") reason=" + reason);
    }

    // ------------------------------------------------------------------ helpers

    private Map<Long, Item> pendingItems(AnswerSheet sh) {
        Map<Long, Item> m = new LinkedHashMap<>();
        items.findBySheetIdOrderByIdAsc(sh.getId()).stream().filter(i -> Scorer.PENDING.equals(i.getOutcome())).forEach(i -> m.put(i.getId(), i));
        return m;
    }

    private static void checkMarks(BigDecimal m, BigDecimal max) {
        if (m.signum() < 0 || m.compareTo(max) > 0) throw ApiException.badRequest("INVALID_MARKS", "Marks must be between 0 and " + max);
        if (m.multiply(BigDecimal.valueOf(4)).stripTrailingZeros().scale() > 0) throw ApiException.badRequest("INVALID_MARKS", "Use steps of 0.25");
    }

    private AssignmentView view(Assignment a, boolean detail) {
        AnswerSheet sh = sheets.findById(a.getSheetId()).orElseThrow();
        Map<Long, ManualMark> saved = new HashMap<>();
        marks.findByAssignmentId(a.getId()).forEach(x -> saved.put(x.getItemId(), x));
        List<Item> its = items.findBySheetIdOrderByIdAsc(sh.getId()).stream().filter(i -> saved.containsKey(i.getId())
                || ("MANUAL".equals(i.getMode()) && (Scorer.PENDING.equals(i.getOutcome()) || Scorer.MARKED.equals(i.getOutcome())))).toList();
        List<ItemView> out = new ArrayList<>();
        if (detail) {
            AnswerKey key = sh.getKeyId() == null ? null : keys.findById(sh.getKeyId()).orElse(null);
            Map<String, AnswerKeyDoc.Item> k = key == null ? Map.of() : AnswerKeyDoc.parse(support.read(key.getKeyJson())).byKey();
            Map<String, JsonNode> questions = questions(key);
            for (Item i : its) {
                ManualMark mm = saved.get(i.getId());
                AnswerKeyDoc.Item ki = k.get(i.getQuestionKey());
                out.add(new ItemView(i.getId(), i.getQuestionKey(), i.getSectionCode(), i.getQType(), i.getMaxMarks(), questions.get(i.getQuestionKey()),
                        i.getAnswerJson() == null ? null : support.read(i.getAnswerJson()), ki == null ? null : ki.key().get("modelAnswer"),
                        ki == null ? null : ki.key().get("rubric"), mm == null ? null : mm.getMarks(), mm == null ? null : mm.getCommentText(),
                        Scorer.MARKED.equals(i.getOutcome()) ? i.getAwarded() : null));
            }
        }
        int marked = (int) saved.values().stream().filter(x -> x.getMarks() != null).count();
        return new AssignmentView(a.getId(), sh.getSheetRef(), sh.getExamCode(), a.getEvaluator(), a.getStatus(), a.getAssignedAt(), a.getDeadline(),
                a.getSubmittedAt(), a.getFinalisedBy(), its.size(), marked, out);
    }

    /** Question content per question key from the paper stored with the answer key (for display only). */
    public Map<String, JsonNode> questions(AnswerKey key) {
        Map<String, JsonNode> m = new HashMap<>();
        if (key == null || key.getPaperJson() == null) return m;
        for (JsonNode s : support.read(key.getPaperJson()).path("sections")) {
            for (JsonNode q : s.path("questions")) m.put(AnswerKeyDoc.questionKey(s.path("code").asText(), q.path("q").asInt()), q.path("content"));
        }
        return m;
    }
}
