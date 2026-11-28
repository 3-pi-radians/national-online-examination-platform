package org.noep.sa3.delivery.cloud;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.sa3.delivery.edge.NationalLink;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The national (cloud) side of exam delivery: receives answer events and final submissions from centre edge servers
 * (idempotently), verifies snapshot hashes, and hands each submission to SA4 – retrying until SA4 accepts it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NationalStore implements NationalLink {

    private final CloudAnswerEventRepository events;
    private final CloudSubmissionRepository submissions;
    private final EvaluationHandoff sa4;
    private final AuditService audit;
    private final TransactionTemplate tx;

    @Override
    @Transactional
    public List<String> pushEvents(List<EventRecord> batch) {
        List<String> held = new ArrayList<>();
        for (EventRecord r : batch) {
            if (!events.existsByEventId(r.eventId())) {
                CloudAnswerEvent e = new CloudAnswerEvent();
                e.setEventId(r.eventId());
                e.setCentreCode(r.centreCode());
                e.setSessionRef(r.sessionRef());
                e.setSeq(r.seq());
                e.setQuestionKey(r.questionKey());
                e.setPayloadHash(r.payloadHash());
                e.setReceivedAt(Instant.now());
                events.save(e);
            }
            held.add(r.eventId());
        }
        return held;
    }

    @Override
    public boolean pushSubmission(SubmissionRecord r) {
        if (!EdgeCrypto.sha256(r.snapshotJson()).equals(r.sha256())) {
            audit.recordAs("SYSTEM", "NATIONAL", "CBT_SNAPSHOT_REJECTED", "CBT_SESSION", r.sessionRef(), "hash mismatch");
            return false;
        }
        Boolean isNew = tx.execute(t -> {
            if (submissions.findBySessionRef(r.sessionRef()).isPresent()) return false;
            CloudSubmission s = new CloudSubmission();
            s.setSessionRef(r.sessionRef());
            s.setCentreCode(r.centreCode());
            s.setExamCode(r.examCode());
            s.setNeid(r.neid());
            s.setFinalSeq(r.finalSeq());
            s.setSnapshotJson(r.snapshotJson());
            s.setSha256(r.sha256());
            s.setReceivedAt(Instant.now());
            s.setSa4Status("PENDING");
            submissions.save(s);
            return true;
        });
        if (Boolean.TRUE.equals(isNew)) {
            audit.recordAs("SYSTEM", "NATIONAL", "CBT_SUBMISSION_RECEIVED", "CBT_SESSION", r.sessionRef(), "sha256=" + r.sha256());
            deliverToSa4(r.sessionRef());
        }
        return true;
    }

    /** Hands a received submission to SA4; failures stay PENDING / FAILED and are retried. */
    public void deliverToSa4(String sessionRef) {
        tx.executeWithoutResult(t -> {
            CloudSubmission s = submissions.findBySessionRef(sessionRef).orElseThrow();
            if ("DELIVERED".equals(s.getSa4Status())) return;
            try {
                EvaluationHandoff.Receipt rc = sa4.deliver(new EvaluationHandoff.AnswerSnapshot(s.getSessionRef(), s.getNeid(), s.getExamCode(),
                        s.getFinalSeq(), s.getSnapshotJson(), s.getSha256()));
                s.setSa4Status(rc.accepted() ? "DELIVERED" : "FAILED");
                s.setSa4Receipt(rc.receiptRef());
                s.setSa4DeliveredAt(rc.accepted() ? rc.receivedAt() : null);
                s.setSa4Error(rc.accepted() ? null : rc.detail());
            } catch (RuntimeException e) {
                s.setSa4Status("PENDING");
                s.setSa4Error(e.getMessage() == null ? "error" : e.getMessage().substring(0, Math.min(300, e.getMessage().length())));
            }
            submissions.save(s);
            if ("DELIVERED".equals(s.getSa4Status())) {
                audit.recordAs("SYSTEM", "NATIONAL", "CBT_SNAPSHOT_TO_SA4", "CBT_SESSION", sessionRef, "receipt=" + s.getSa4Receipt());
            }
        });
    }

    @Scheduled(fixedDelayString = "${noep.cbt.sync-interval-ms:5000}", initialDelay = 12000)
    public void retrySa4() {
        submissions.findBySa4StatusNot("DELIVERED").forEach(s -> {
            try {
                deliverToSa4(s.getSessionRef());
            } catch (RuntimeException e) {
                log.warn("SA4 handoff of {} failed: {}", s.getSessionRef(), e.getMessage());
            }
        });
    }
}
