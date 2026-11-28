package org.noep.sa3.delivery.edge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Manual and automatic submission. Submission is final at the edge: the session is locked, the last sequence
 * number recorded and an immutable answer snapshot (with its SHA-256) written. Reaching the national server – and
 * from there SA4 – happens afterwards through synchronisation, and is reported separately.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubmissionService {

    static final ObjectMapper CANONICAL = JsonMapper.builder().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true).build();

    private final ExamSessionRepository sessions;
    private final CheckinRepository checkins;
    private final SnapshotRepository snapshots;
    private final AnswerService answers;
    private final AnswerCodec codec;
    private final BundleStore bundles;
    private final SessionService sessionService;
    private final EdgeSyncService sync;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public record Receipt(String sessionRef, Instant submittedAt, String mode, long finalSeq, int answered, int total, String snapshotHash,
                          String cloudStatus) {}

    /**
     * @param expectedLastSeq the terminal's last sequence number; if the edge has not received everything up to it,
     *                        the terminal must send its pending answers first
     */
    @Transactional
    public Receipt submit(String sessionRef, Long candidateId, Long expectedLastSeq) {
        ExamSession x = sessions.lockById(sessionService.mine(sessionRef, candidateId).getId()).orElseThrow();
        if (SessionService.SUBMITTED.equals(x.getStatus())) return receipt(x);     // repeated request: same result
        if (!SessionService.IN_PROGRESS.equals(x.getStatus())) throw ApiException.conflict("SESSION_NOT_STARTED", "The examination has not been started");
        if (expectedLastSeq != null && expectedLastSeq > x.getLastSeq()) {
            throw ApiException.conflict("PENDING_ANSWERS", "Some answers have not reached the centre server yet; they are being sent");
        }
        Receipt r = finalise(x, "MANUAL");
        sync.afterCommit(x.getCentreCode());
        return r;
    }

    /** Auto-submits sessions whose deadline (plus the in-flight grace) has passed. */
    @Scheduled(fixedDelayString = "${noep.cbt.auto-submit-interval-ms:10000}", initialDelay = 15000)
    public void autoSubmitDue() {
        Instant cutoff = Instant.now().minus(AnswerService.GRACE);
        List<ExamSession> due = sessions.findByStatusIn(List.of(SessionService.IN_PROGRESS)).stream()
                .filter(s -> s.getEndsAt().isBefore(cutoff)).toList();
        for (ExamSession s : due) {
            try {
                tx.executeWithoutResult(t -> {
                    ExamSession x = sessions.lockById(s.getId()).orElseThrow();
                    if (SessionService.IN_PROGRESS.equals(x.getStatus())) finalise(x, "AUTO");
                });
                sync.afterCommit(s.getCentreCode());
            } catch (RuntimeException e) {
                log.warn("Auto-submit of {} failed: {}", s.getSessionRef(), e.getMessage());
            }
        }
    }

    /** Called by the terminal when its countdown reaches zero; the edge decides whether time is really up. */
    @Transactional
    public Receipt timeUp(String sessionRef, Long candidateId) {
        ExamSession x = sessions.lockById(sessionService.mine(sessionRef, candidateId).getId()).orElseThrow();
        if (SessionService.SUBMITTED.equals(x.getStatus())) return receipt(x);
        if (Instant.now().isBefore(x.getEndsAt())) throw ApiException.conflict("TIME_REMAINING", "Time is not up yet");
        Receipt r = finalise(x, "AUTO");
        sync.afterCommit(x.getCentreCode());
        return r;
    }

    @Transactional(readOnly = true)
    public Receipt receipt(String sessionRef, Long candidateId) {
        return receipt(sessionService.mine(sessionRef, candidateId));
    }

    Receipt finalise(ExamSession x, String mode) {
        Instant now = Instant.now();
        Checkin c = checkins.findById(x.getCheckinId()).orElseThrow();
        BundleStore.ReleasedPaper paper = bundles.open(x.getBundleRef(), now.isBefore(x.getStartsAt()) ? x.getStartsAt() : now);
        ObjectNode root = CANONICAL.createObjectNode();
        root.put("contract", "sa3.answer-snapshot.v1");
        root.put("sessionRef", x.getSessionRef());
        root.put("candidateNeid", c.getNeid());
        root.put("applicationNumber", c.getApplicationNo());
        root.put("examCode", c.getExamCode());
        root.put("centreCode", c.getCentreCode());
        root.put("seat", c.getSeatLabel());
        root.put("shiftCode", c.getShiftCode());
        root.put("bundleRef", x.getBundleRef());
        root.put("paperRef", paper.bundle().getPaperRef());
        root.put("paperVersion", paper.bundle().getPaperVersion());
        root.put("set", paper.bundle().getSetLabel());
        root.put("startedAt", String.valueOf(x.getStartedAt()));
        root.put("submittedAt", now.toString());
        root.put("submitMode", mode);
        root.put("finalSeq", x.getLastSeq());
        root.put("totalQuestions", paper.questionKeys().size());
        ArrayNode arr = root.putArray("answers");
        int answered = 0;
        Map<String, Answer> cur = answers.current(x);
        for (String key : paper.questionKeys()) {
            Answer a = cur.get(key);
            JsonNode value = a == null ? null : codec.open(x, key, a.getAnswerEnc());
            boolean has = value != null && !value.isNull() && !(value.isTextual() && value.asText().isBlank())
                    && !(value.isArray() && value.isEmpty()) && !(value.isObject() && value.isEmpty());
            if (has) answered++;
            ObjectNode o = arr.addObject();
            o.put("questionKey", key);
            o.set("answer", has ? value : null);
            o.put("markedForReview", a != null && a.isMarked());
            o.put("seq", a == null ? 0 : a.getSeq());
        }
        root.put("answered", answered);
        String body;
        try {
            body = CANONICAL.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        Snapshot s = new Snapshot();
        s.setSessionId(x.getId());
        s.setSnapshotJson(body);
        s.setSha256(EdgeCrypto.sha256(body));
        s.setFinalSeq(x.getLastSeq());
        s.setCreatedAt(now);
        snapshots.save(s);
        x.setStatus(SessionService.SUBMITTED);
        x.setSubmittedAt(now);
        x.setSubmitMode(mode);
        x.setFinalSeq(x.getLastSeq());
        sessions.save(x);
        audit.recordAs("AUTO".equals(mode) ? "SYSTEM" : "CANDIDATE", String.valueOf(x.getCandidateId()), "CBT_SUBMITTED", "CBT_SESSION",
                x.getSessionRef(), "mode=" + mode + " finalSeq=" + x.getLastSeq() + " answered=" + answered + " sha256=" + s.getSha256());
        return new Receipt(x.getSessionRef(), now, mode, x.getLastSeq(), answered, paper.questionKeys().size(), s.getSha256(), "PENDING");
    }

    private Receipt receipt(ExamSession x) {
        Snapshot s = snapshots.findBySessionId(x.getId()).orElseThrow();
        JsonNode n;
        try {
            n = CANONICAL.readTree(s.getSnapshotJson());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new Receipt(x.getSessionRef(), x.getSubmittedAt(), x.getSubmitMode(), s.getFinalSeq(), n.path("answered").asInt(),
                n.path("totalQuestions").asInt(), s.getSha256(), s.getCloudSyncedAt() == null ? "PENDING" : "SYNCED");
    }
}
