package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.noep.sa4.evaluation.data.*;
import org.noep.sa4.evaluation.domain.AnswerKeyDoc;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Answer keys and challenges. A key received from the vault is reviewed and published as PROVISIONAL with a
 * challenge deadline; candidates challenge questions; subject experts recommend; an evaluation administrator decides.
 * Publishing the FINAL key creates a new version with the accepted corrections and re-marks every affected sheet.
 */
@Service
@RequiredArgsConstructor
public class AnswerKeyService {

    private final AnswerKeyRepository keys;
    private final ChallengeRepository challenges;
    private final AnswerSheetRepository sheets;
    private final ExamConfigRepository configs;
    private final EvaluationEngine engine;
    private final ManualEvaluationService manual;
    private final AdminDirectoryApi directory;
    private final EventRepository events;
    private final EvalSupport support;

    public record KeyRow(Long id, String keyRef, String examCode, String paperRef, int paperVersion, String setLabel, int versionNo, String source,
                         String status, Instant challengeDeadline, Instant publishedAt, String publishedBy, String notes, Instant createdAt,
                         long challenges, long undecided, long sheets) {}

    public record KeyQuestion(String questionKey, String sectionCode, String type, String evaluation, String marks, String negativeMarks,
                              JsonNode key, JsonNode question) {}

    public record KeyDetail(KeyRow key, List<KeyQuestion> questions) {}

    public record ChallengeView(Long id, String challengeRef, String examCode, String keyRef, int keyVersion, String questionKey, String neid,
                                String explanation, String docName, String feeStatus, String status, String expert, String expertReason,
                                JsonNode proposedKey, String decidedBy, String decisionReason, Instant createdAt, Instant decidedAt,
                                List<Map<String, Object>> history) {}

    public record ChallengeRequest(String keyRef, String questionKey, String explanation, String docName, String docType, String docBase64) {}

    // ------------------------------------------------------------------ keys

    @Transactional(readOnly = true)
    public List<KeyRow> list(String exam) {
        List<AnswerKey> ks = exam == null ? keys.findAllByOrderByCreatedAtDesc() : keys.findByExamCodeOrderByPaperRefAscSetLabelAscVersionNoDesc(exam);
        return ks.stream().map(this::row).toList();
    }

    @Transactional(readOnly = true)
    public KeyDetail detail(String keyRef) {
        AnswerKey k = keys.findByKeyRef(keyRef).orElseThrow(() -> ApiException.notFound("Answer key"));
        return new KeyDetail(row(k), questions(k, true));
    }

    @Transactional
    public KeyRow publishProvisional(String keyRef, Instant deadline) {
        AnswerKey k = keys.findByKeyRef(keyRef).orElseThrow(() -> ApiException.notFound("Answer key"));
        if (!"RECEIVED".equals(k.getStatus())) throw ApiException.conflict("INVALID_STATE", "Only a newly received key can be published as provisional (this one is " + k.getStatus() + ")");
        if (deadline == null || !deadline.isAfter(Instant.now())) throw ApiException.badRequest("DEADLINE", "Set a challenge deadline in the future");
        k.setStatus("PROVISIONAL");
        k.setChallengeDeadline(deadline);
        k.setPublishedAt(Instant.now());
        k.setPublishedBy(support.actor());
        keys.save(k);
        support.audit("EV_KEY_PROVISIONAL", "ANSWER_KEY", keyRef, k.getExamCode() + " deadline=" + deadline);
        notifySheets(k, "Provisional answer key published", "the provisional answer key for " + k.getExamCode()
                + " is available in your results area. You may challenge answers until " + deadline + ".");
        return row(k);
    }

    @Transactional
    public KeyRow publishFinal(String keyRef, String note) {
        AnswerKey k = keys.findByKeyRef(keyRef).orElseThrow(() -> ApiException.notFound("Answer key"));
        if (!"PROVISIONAL".equals(k.getStatus()) && !"RECEIVED".equals(k.getStatus())) {
            throw ApiException.conflict("INVALID_STATE", "This key is " + k.getStatus());
        }
        if ("PROVISIONAL".equals(k.getStatus()) && k.getChallengeDeadline() != null && Instant.now().isBefore(k.getChallengeDeadline())) {
            throw ApiException.conflict("CHALLENGE_WINDOW_OPEN", "The challenge window is open until " + k.getChallengeDeadline());
        }
        List<Challenge> cs = challenges.findAll().stream().filter(c -> c.getKeyId().equals(k.getId())).toList();
        long undecided = cs.stream().filter(c -> !Set.of("ACCEPTED", "REJECTED").contains(c.getStatus())).count();
        if (undecided > 0) throw ApiException.conflict("CHALLENGES_PENDING", undecided + " challenge(s) still need a decision");
        ObjectNode doc = (ObjectNode) support.read(k.getKeyJson()).deepCopy();
        Map<String, JsonNode> corrections = new LinkedHashMap<>();
        cs.stream().filter(c -> "ACCEPTED".equals(c.getStatus())).sorted(Comparator.comparing(Challenge::getDecidedAt))
                .forEach(c -> corrections.put(c.getQuestionKey(), support.read(c.getProposedKeyJson())));
        for (JsonNode s : doc.path("sections")) {
            for (JsonNode a : s.path("answers")) {
                String qk = AnswerKeyDoc.questionKey(s.path("code").asText(), a.path("q").asInt());
                if (corrections.containsKey(qk)) ((ObjectNode) a).set("key", corrections.get(qk));
            }
        }
        AnswerKey f = new AnswerKey();
        f.setKeyRef(Refs.prefixed("KEY", 10));
        f.setExamCode(k.getExamCode());
        f.setPaperRef(k.getPaperRef());
        f.setPaperVersion(k.getPaperVersion());
        f.setSetLabel(k.getSetLabel());
        f.setVersionNo(k.getVersionNo() + 1);
        f.setSource(corrections.isEmpty() ? k.getSource() : "CHALLENGE_REVISION");
        f.setSa2ExportRef(null);
        f.setSa2Revision(k.getSa2Revision());
        f.setStatus("FINAL");
        f.setKeyJson(doc.toString());
        f.setPaperJson(k.getPaperJson());
        f.setSha256(Hashing.sha256Hex(doc.toString()));
        f.setPublishedAt(Instant.now());
        f.setPublishedBy(support.actor());
        f.setNotes((corrections.isEmpty() ? "Final key – no corrections" : "Final key – corrected " + String.join(", ", corrections.keySet()))
                + (note == null || note.isBlank() ? "" : ". " + note));
        f.setCreatedAt(Instant.now());
        k.setStatus("SUPERSEDED");
        keys.saveAndFlush(k);
        keys.save(f);
        int recalculated = 0;
        for (AnswerSheet sh : sheets.findByExamCodeAndPaperRefAndPaperVersionAndSetLabel(f.getExamCode(), f.getPaperRef(), f.getPaperVersion(), f.getSetLabel())) {
            engine.evaluate(sh, "final answer key v" + f.getVersionNo());
            recalculated++;
        }
        support.audit("EV_KEY_FINAL", "ANSWER_KEY", f.getKeyRef(), f.getExamCode() + " v" + f.getVersionNo() + " corrections=" + corrections.keySet()
                + " sheetsRecalculated=" + recalculated);
        notifySheets(f, "Final answer key published", "the final answer key for " + f.getExamCode() + " has been published"
                + (corrections.isEmpty() ? "." : "; " + corrections.size() + " question(s) were corrected after challenges and all scores recalculated."));
        return row(f);
    }

    // ------------------------------------------------------------------ candidate view and challenges

    /** Published keys (provisional or final) for examinations the candidate wrote, with their own responses. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> candidateKeys(Long candidateId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AnswerSheet sh : sheets.findByCandidateIdOrderByIdDesc(candidateId)) {
            if (EvaluationEngine.INVALID.equals(sh.getStatus())) continue;
            Optional<AnswerKey> pub = keys.findByExamCodeAndPaperRefAndPaperVersionAndSetLabelOrderByVersionNoDesc(sh.getExamCode(), sh.getPaperRef(),
                    sh.getPaperVersion(), sh.getSetLabel()).stream().filter(k -> Set.of("PROVISIONAL", "FINAL").contains(k.getStatus())).findFirst();
            if (pub.isEmpty()) continue;
            AnswerKey k = pub.get();
            Map<String, JsonNode> mine = engine.answers(sh);
            List<Map<String, Object>> qs = new ArrayList<>();
            for (KeyQuestion q : questions(k, false)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("question", q);
                m.put("yourAnswer", mine.get(q.questionKey()));
                qs.add(m);
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("examCode", k.getExamCode());
            e.put("keyRef", k.getKeyRef());
            e.put("status", k.getStatus());
            e.put("versionNo", k.getVersionNo());
            e.put("challengeDeadline", k.getChallengeDeadline());
            e.put("challengeOpen", "PROVISIONAL".equals(k.getStatus()) && k.getChallengeDeadline() != null && Instant.now().isBefore(k.getChallengeDeadline()));
            e.put("challengeFeePaise", configs.findById(k.getExamCode()).map(ExamConfig::getChallengeFeePaise).orElse(0));
            e.put("questions", qs);
            out.add(e);
        }
        return out;
    }

    @Transactional
    public ChallengeView submit(Long candidateId, String neid, ChallengeRequest r) {
        AnswerKey k = keys.findByKeyRef(r.keyRef()).orElseThrow(() -> ApiException.notFound("Answer key"));
        if (!"PROVISIONAL".equals(k.getStatus()) || k.getChallengeDeadline() == null || !Instant.now().isBefore(k.getChallengeDeadline())) {
            throw ApiException.conflict("CHALLENGE_CLOSED", "Challenges are not open for this answer key");
        }
        boolean wrote = sheets.findByCandidateIdOrderByIdDesc(candidateId).stream().anyMatch(s -> k.getExamCode().equals(s.getExamCode())
                && k.getPaperRef().equals(s.getPaperRef()) && k.getSetLabel().equals(s.getSetLabel()));
        if (!wrote) throw ApiException.forbidden("You can challenge only the answer key of a paper you wrote");
        if (!AnswerKeyDoc.parse(support.read(k.getKeyJson())).byKey().containsKey(r.questionKey())) throw ApiException.badRequest("UNKNOWN_QUESTION", "No such question");
        if (r.explanation() == null || r.explanation().trim().length() < 20 || r.explanation().length() > 2000) {
            throw ApiException.badRequest("EXPLANATION", "Explain the challenge in 20–2000 characters");
        }
        boolean dup = challenges.findByCandidateIdOrderByCreatedAtDesc(candidateId).stream().anyMatch(c -> c.getKeyId().equals(k.getId()) && c.getQuestionKey().equals(r.questionKey()));
        if (dup) throw ApiException.conflict("ALREADY_CHALLENGED", "You have already challenged this question");
        EvalSupport.Upload doc = support.upload(r.docName(), r.docType(), r.docBase64());
        Challenge c = new Challenge();
        c.setChallengeRef(Refs.prefixed("CHL", 10));
        c.setExamCode(k.getExamCode());
        c.setKeyId(k.getId());
        c.setQuestionKey(r.questionKey());
        c.setCandidateId(candidateId);
        c.setNeid(neid);
        c.setExplanation(r.explanation().trim());
        if (doc != null) {
            c.setDocName(doc.name());
            c.setDocType(doc.type());
            c.setDocContent(doc.content());
            c.setDocSha256(doc.sha256());
        }
        c.setFeeStatus(configs.findById(k.getExamCode()).map(ExamConfig::getChallengeFeePaise).orElse(0) > 0 ? "PAID" : "WAIVED");
        c.setStatus("SUBMITTED");
        c.setCreatedAt(Instant.now());
        challenges.save(c);
        support.event("CHALLENGE", c.getId(), "SUBMITTED", "Challenge submitted for " + r.questionKey(), true);
        support.audit("EV_CHALLENGE_SUBMITTED", "CHALLENGE", c.getChallengeRef(), k.getExamCode() + " " + r.questionKey());
        return view(c);
    }

    @Transactional(readOnly = true)
    public List<ChallengeView> mine(Long candidateId) {
        return challenges.findByCandidateIdOrderByCreatedAtDesc(candidateId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<ChallengeView> listChallenges(String exam) {
        boolean admin = support.has("EVAL_MANAGE");
        return (exam == null ? challenges.findAllByOrderByCreatedAtDesc() : challenges.findByExamCodeOrderByCreatedAtDesc(exam)).stream()
                .filter(c -> admin || support.actor().equals(c.getExpert())).map(this::view).toList();
    }

    @Transactional
    public ChallengeView assignExpert(String ref, String expert) {
        Challenge c = challenge(ref);
        if (!Set.of("SUBMITTED", "ASSIGNED").contains(c.getStatus())) throw ApiException.conflict("INVALID_STATE", "This challenge is " + c.getStatus());
        boolean ok = directory.withAnyRole(List.of("SUBJECT_EXPERT")).stream().anyMatch(a -> a.active() && a.username().equals(expert)
                && support.inScope(a.username(), c.getExamCode()));
        if (!ok) throw ApiException.unprocessable("EXPERT_NOT_ELIGIBLE", expert + " is not a subject expert for " + c.getExamCode());
        c.setExpert(expert);
        c.setStatus("ASSIGNED");
        support.event("CHALLENGE", c.getId(), "ASSIGNED", "Assigned to subject expert " + expert, false);
        support.event("CHALLENGE", c.getId(), "UNDER_REVIEW", "Your challenge is being reviewed by a subject expert", true);
        support.audit("EV_CHALLENGE_ASSIGNED", "CHALLENGE", ref, "expert=" + expert);
        return view(c);
    }

    /** Subject expert's recommendation; acceptance needs the corrected key (or {"bonus":true} to drop the question). */
    @Transactional
    public ChallengeView recommend(String ref, boolean accept, String reason, JsonNode correctedKey) {
        Challenge c = challenge(ref);
        if (!support.actor().equals(c.getExpert())) throw ApiException.forbidden("This challenge is not assigned to you");
        if (!"ASSIGNED".equals(c.getStatus())) throw ApiException.conflict("INVALID_STATE", "This challenge is " + c.getStatus());
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "Give the reason for your recommendation");
        if (accept) {
            if (correctedKey == null || !correctedKey.isObject() || correctedKey.isEmpty()) {
                throw ApiException.badRequest("CORRECTION_REQUIRED", "Give the corrected answer, or drop the question for everyone");
            }
            c.setProposedKeyJson(correctedKey.toString());
        }
        c.setStatus(accept ? "RECOMMENDED_ACCEPT" : "RECOMMENDED_REJECT");
        c.setExpertReason(reason.trim());
        support.event("CHALLENGE", c.getId(), c.getStatus(), reason.trim(), false);
        support.audit("EV_CHALLENGE_RECOMMENDED", "CHALLENGE", ref, c.getStatus());
        return view(c);
    }

    /** Final decision by an evaluation administrator: confirm or overrule the expert, with a reason. */
    @Transactional
    public ChallengeView decide(String ref, boolean accept, String reason, JsonNode correctedKey) {
        Challenge c = challenge(ref);
        if (!Set.of("RECOMMENDED_ACCEPT", "RECOMMENDED_REJECT").contains(c.getStatus())) {
            throw ApiException.conflict("INVALID_STATE", "A subject expert must review the challenge first");
        }
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "Give the reason for the decision");
        if (accept) {
            if (correctedKey != null && correctedKey.isObject() && !correctedKey.isEmpty()) c.setProposedKeyJson(correctedKey.toString());
            if (c.getProposedKeyJson() == null) throw ApiException.badRequest("CORRECTION_REQUIRED", "Give the corrected answer");
        }
        c.setStatus(accept ? "ACCEPTED" : "REJECTED");
        c.setDecidedBy(support.actor());
        c.setDecisionReason(reason.trim());
        c.setDecidedAt(Instant.now());
        support.event("CHALLENGE", c.getId(), c.getStatus(), (accept ? "Challenge accepted: " : "Challenge rejected: ") + reason.trim(), true);
        support.audit("EV_CHALLENGE_DECIDED", "CHALLENGE", ref, c.getStatus() + " reason=" + reason.trim());
        support.notifyCandidate(c.getCandidateId(), "Answer key challenge " + c.getChallengeRef(), "your challenge on question " + c.getQuestionKey()
                + " of " + c.getExamCode() + " was " + (accept ? "accepted" : "rejected") + ". " + reason.trim());
        return view(c);
    }

    @Transactional(readOnly = true)
    public EvalSupport.Upload document(String ref, Long candidateId) {
        Challenge c = challenge(ref);
        if (candidateId != null && !candidateId.equals(c.getCandidateId())) throw ApiException.notFound("Challenge");
        if (candidateId == null && !support.has("EVAL_MANAGE") && !support.actor().equals(c.getExpert())) throw ApiException.notFound("Challenge");
        if (c.getDocContent() == null) throw ApiException.notFound("Document");
        return new EvalSupport.Upload(c.getDocName(), c.getDocType(), c.getDocContent(), c.getDocSha256());
    }

    // ------------------------------------------------------------------ helpers

    private Challenge challenge(String ref) {
        return challenges.findByChallengeRef(ref).orElseThrow(() -> ApiException.notFound("Challenge"));
    }

    private List<KeyQuestion> questions(AnswerKey k, boolean full) {
        Map<String, JsonNode> q = manual.questions(k);
        List<KeyQuestion> out = new ArrayList<>();
        for (AnswerKeyDoc.Section s : AnswerKeyDoc.parse(support.read(k.getKeyJson())).sections()) {
            for (AnswerKeyDoc.Item i : s.items()) {
                JsonNode key = i.key();
                if (!full && key != null && key.isObject() && (key.has("modelAnswer") || key.has("rubric"))) {
                    ObjectNode o = ((ObjectNode) key).deepCopy();
                    o.remove("rubric");       // marking rubrics stay internal; model answers may be shown
                    key = o;
                }
                out.add(new KeyQuestion(i.questionKey(), s.code(), i.type(), i.evaluation(), i.marks().toPlainString(),
                        i.negativeMarks() == null ? "0" : i.negativeMarks().toPlainString(), key, q.get(i.questionKey())));
            }
        }
        return out;
    }

    private void notifySheets(AnswerKey k, String subject, String body) {
        sheets.findByExamCodeAndPaperRefAndPaperVersionAndSetLabel(k.getExamCode(), k.getPaperRef(), k.getPaperVersion(), k.getSetLabel())
                .forEach(s -> support.notifyCandidate(s.getCandidateId(), subject, body));
    }

    private KeyRow row(AnswerKey k) {
        List<Challenge> cs = challenges.findAll().stream().filter(c -> c.getKeyId().equals(k.getId())).toList();
        long sh = sheets.findByExamCodeAndPaperRefAndPaperVersionAndSetLabel(k.getExamCode(), k.getPaperRef(), k.getPaperVersion(), k.getSetLabel()).size();
        return new KeyRow(k.getId(), k.getKeyRef(), k.getExamCode(), k.getPaperRef(), k.getPaperVersion(), k.getSetLabel(), k.getVersionNo(), k.getSource(),
                k.getStatus(), k.getChallengeDeadline(), k.getPublishedAt(), k.getPublishedBy(), k.getNotes(), k.getCreatedAt(), cs.size(),
                cs.stream().filter(c -> !Set.of("ACCEPTED", "REJECTED").contains(c.getStatus())).count(), sh);
    }

    private ChallengeView view(Challenge c) {
        AnswerKey k = keys.findById(c.getKeyId()).orElseThrow();
        boolean staff = !org.noep.common.security.CurrentPrincipal.optional().map(p -> p.isCandidate()).orElse(false);
        List<Map<String, Object>> hist = events.findByEntityTypeAndEntityIdOrderByAtAsc("CHALLENGE", c.getId()).stream()
                .filter(e -> staff || e.isPublicNote())
                .map(e -> Map.<String, Object>of("at", e.getAt(), "action", e.getAction(), "note", e.getNote() == null ? "" : e.getNote(),
                        "actor", staff ? e.getActor() : "NOEP")).toList();
        String status = staff ? c.getStatus() : (c.getStatus().startsWith("RECOMMENDED") || "ASSIGNED".equals(c.getStatus()) ? "UNDER_REVIEW" : c.getStatus());
        return new ChallengeView(c.getId(), c.getChallengeRef(), c.getExamCode(), k.getKeyRef(), k.getVersionNo(), c.getQuestionKey(), staff ? c.getNeid() : null,
                c.getExplanation(), c.getDocName(), c.getFeeStatus(), status, staff ? c.getExpert() : null, staff ? c.getExpertReason() : null,
                staff && c.getProposedKeyJson() != null ? support.read(c.getProposedKeyJson()) : null, staff ? c.getDecidedBy() : null,
                Set.of("ACCEPTED", "REJECTED").contains(c.getStatus()) || staff ? c.getDecisionReason() : null, c.getCreatedAt(), c.getDecidedAt(), hist);
    }
}
