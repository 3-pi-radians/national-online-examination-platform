package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.sa1.candidate.api.CandidateDirectoryApi;
import org.noep.sa4.evaluation.api.AnswerKeyIntakeApi;
import org.noep.sa4.evaluation.api.AnswerSheetIntakeApi;
import org.noep.sa4.evaluation.data.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Receives answer sheets from SA3 and answer keys from SA2. A sheet enters evaluation only after its hash is verified
 * and its content is complete; a key version triggers evaluation of every sheet written on that paper set.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntakeService implements AnswerSheetIntakeApi, AnswerKeyIntakeApi {

    private final AnswerSheetRepository sheets;
    private final AnswerKeyRepository keys;
    private final EvaluationEngine engine;
    private final CandidateDirectoryApi candidates;
    private final EvalSupport support;

    @Override
    @Transactional
    public AnswerSheetIntakeApi.Receipt receive(Submission s) {
        Instant now = Instant.now();
        if (s.snapshotJson() == null || s.sha256() == null || !Hashing.sha256Hex(s.snapshotJson()).equals(s.sha256())) {
            support.audit("EV_SHEET_REJECTED", "ANSWER_SHEET", s.sessionRef(), "reason=hash mismatch");
            return new AnswerSheetIntakeApi.Receipt(false, null, now, "SHA-256 does not match the snapshot; sheet not accepted");
        }
        Optional<AnswerSheet> dup = sheets.findBySessionRef(s.sessionRef());
        if (dup.isPresent()) {
            boolean same = dup.get().getSha256().equals(s.sha256());
            return new AnswerSheetIntakeApi.Receipt(same, same ? dup.get().getSheetRef() : null, dup.get().getReceivedAt(),
                    same ? "Already received" : "A different snapshot was already received for this session");
        }
        JsonNode snap = support.read(s.snapshotJson());
        AnswerSheet sh = new AnswerSheet();
        sh.setSheetRef(Refs.prefixed("SHT", 10));
        sh.setSessionRef(s.sessionRef());
        sh.setExamCode(s.examCode());
        sh.setNeid(s.candidateNeid());
        sh.setCandidateId(candidates.byNeid(s.candidateNeid()).map(CandidateDirectoryApi.CandidateSummary::id).orElse(null));
        sh.setApplicationNo(snap.path("applicationNumber").asText(null));
        sh.setCentreCode(snap.path("centreCode").asText(null));
        sh.setShiftCode(snap.path("shiftCode").asText(null));
        sh.setPaperRef(snap.path("paperRef").asText(null));
        sh.setPaperVersion(snap.hasNonNull("paperVersion") ? snap.get("paperVersion").asInt() : null);
        sh.setSetLabel(snap.path("set").asText(null));
        sh.setSubmittedAt(snap.hasNonNull("submittedAt") ? Instant.parse(snap.get("submittedAt").asText()) : null);
        sh.setFinalSeq(s.finalSeq());
        sh.setSnapshotJson(s.snapshotJson());
        sh.setSha256(s.sha256());
        sh.setReceivedAt(now);
        List<String> problems = validate(s, snap, sh);
        sh.setStatus(problems.isEmpty() ? EvaluationEngine.AWAITING_KEY : EvaluationEngine.INVALID);
        sh.setProblem(problems.isEmpty() ? null : String.join("; ", problems));
        sheets.save(sh);
        support.audit("EV_SHEET_RECEIVED", "ANSWER_SHEET", sh.getSheetRef(), "session=" + s.sessionRef() + " exam=" + s.examCode()
                + (problems.isEmpty() ? "" : " INVALID " + sh.getProblem()));
        if (problems.isEmpty()) engine.evaluate(sh, null);
        return new AnswerSheetIntakeApi.Receipt(true, sh.getSheetRef(), now, problems.isEmpty() ? "Hash verified; queued for evaluation"
                : "Stored for review – " + sh.getProblem());
    }

    private List<String> validate(Submission s, JsonNode snap, AnswerSheet sh) {
        List<String> p = new ArrayList<>();
        if (!s.sessionRef().equals(snap.path("sessionRef").asText())) p.add("session does not match the snapshot");
        if (!s.examCode().equals(snap.path("examCode").asText())) p.add("examination does not match the snapshot");
        if (!s.candidateNeid().equals(snap.path("candidateNeid").asText())) p.add("candidate does not match the snapshot");
        if (s.finalSeq() != snap.path("finalSeq").asLong(-1)) p.add("final sequence does not match");
        if (!snap.path("answers").isArray() || snap.path("answers").size() != snap.path("totalQuestions").asInt(-1)) p.add("answer list is incomplete");
        if (sh.getPaperRef() == null || sh.getPaperVersion() == null || sh.getSetLabel() == null) p.add("paper reference missing");
        if (sh.getCandidateId() == null) p.add("candidate NEID not found in SA1");
        return p;
    }

    @Override
    @Transactional
    public AnswerKeyIntakeApi.Receipt receive(KeyPackage k) {
        Instant now = Instant.now();
        if (k.documentJson() == null || !Hashing.sha256Hex(k.documentJson()).equals(k.sha256())) {
            return new AnswerKeyIntakeApi.Receipt(false, null, now, "SHA-256 does not match the answer-key document");
        }
        if (keys.existsBySa2ExportRef(k.exportRef())) return new AnswerKeyIntakeApi.Receipt(true, k.exportRef(), now, "Already received");
        JsonNode doc = support.read(k.documentJson());
        int created = 0;
        for (JsonNode set : doc.path("sets")) {
            String label = set.path("set").asText();
            List<AnswerKey> prior = keys.findByExamCodeAndPaperRefAndPaperVersionAndSetLabelOrderByVersionNoDesc(k.examCode(), k.paperRef(), k.paperVersion(), label);
            AnswerKey key = new AnswerKey();
            key.setKeyRef(Refs.prefixed("KEY", 10));
            key.setExamCode(k.examCode());
            key.setPaperRef(k.paperRef());
            key.setPaperVersion(k.paperVersion());
            key.setSetLabel(label);
            key.setVersionNo(prior.isEmpty() ? 1 : prior.get(0).getVersionNo() + 1);
            key.setSource("SA2_EXPORT");
            key.setSa2ExportRef(k.exportRef());
            key.setSa2Revision(k.revision());
            key.setStatus("RECEIVED");
            key.setKeyJson(set.toString());
            for (JsonNode paper : doc.path("papers")) if (label.equals(paper.path("set").asText())) key.setPaperJson(paper.toString());
            key.setSha256(Hashing.sha256Hex(set.toString()));
            key.setCreatedAt(now);
            key.setNotes(prior.isEmpty() ? "Approved key received from the paper vault" : "Revised key (paper-vault revision " + k.revision() + ")");
            prior.stream().filter(p -> !"SUPERSEDED".equals(p.getStatus())).forEach(p -> { p.setStatus("SUPERSEDED"); keys.save(p); });
            keys.save(key);
            created++;
            support.audit("EV_KEY_RECEIVED", "ANSWER_KEY", key.getKeyRef(), k.examCode() + " " + k.paperRef() + " set " + label + " v" + key.getVersionNo());
            for (AnswerSheet sh : sheets.findByExamCodeAndPaperRefAndPaperVersionAndSetLabel(k.examCode(), k.paperRef(), k.paperVersion(), label)) {
                engine.evaluate(sh, "answer key v" + key.getVersionNo() + " received from the paper vault");
            }
        }
        if (created == 0) return new AnswerKeyIntakeApi.Receipt(false, null, now, "The package holds no answer-key sets");
        return new AnswerKeyIntakeApi.Receipt(true, Refs.prefixed("SA4KEY", 8), now, created + " answer-key set(s) stored");
    }
}
