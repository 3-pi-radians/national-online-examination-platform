package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Store-and-forward from each centre edge server to the national server. Unsynchronised answer events and
 * submissions stay in the edge database (the outbox) until the national server confirms them; while a centre's
 * internet link is down nothing is lost, and everything is sent when it returns.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EdgeSyncService {

    private final AnswerEventRepository events;
    private final SnapshotRepository snapshots;
    private final ExamSessionRepository sessions;
    private final CheckinRepository checkins;
    private final EdgeNodeService nodes;
    private final NationalLink national;
    private final TransactionTemplate tx;
    private final AuditService audit;

    public record SyncResult(int events, int submissions, List<String> blockedCentres) {}

    @Scheduled(fixedDelayString = "${noep.cbt.sync-interval-ms:5000}", initialDelay = 10000)
    public void scheduled() {
        try {
            syncAll();
        } catch (RuntimeException e) {
            log.warn("Edge synchronisation failed: {}", e.getMessage());
        }
    }

    /** Tries to synchronise right after the current transaction commits (e.g. after a submission). */
    public void afterCommit(String centreCode) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        syncAll();
                    } catch (RuntimeException e) {
                        log.warn("Synchronisation after submission failed: {}", e.getMessage());
                    }
                }
            });
        } else {
            syncAll();
        }
    }

    public synchronized SyncResult syncAll() {
        Map<Long, ExamSession> sessionById = new HashMap<>();
        Set<String> blocked = new TreeSet<>();
        int sentEvents = 0, sentSubs = 0;
        List<AnswerEvent> pending = events.findTop500ByCloudSyncedAtIsNullOrderByIdAsc();
        Map<String, List<AnswerEvent>> byCentre = new LinkedHashMap<>();
        for (AnswerEvent e : pending) {
            ExamSession x = sessionById.computeIfAbsent(e.getSessionId(), id -> sessions.findById(id).orElseThrow());
            byCentre.computeIfAbsent(x.getCentreCode(), k -> new ArrayList<>()).add(e);
        }
        for (Map.Entry<String, List<AnswerEvent>> en : byCentre.entrySet()) {
            String centre = en.getKey();
            if (!nodes.linkUp(centre)) {
                blocked.add(centre);
                continue;
            }
            try {
                List<NationalLink.EventRecord> recs = en.getValue().stream().map(e -> new NationalLink.EventRecord(e.getEventId(), centre,
                        sessionById.get(e.getSessionId()).getSessionRef(), e.getSeq(), e.getQuestionKey(),
                        org.noep.sa3.delivery.security.EdgeCrypto.sha256(String.valueOf(e.getAnswerEnc()) + "|" + e.isMarked()), e.getReceivedAt())).toList();
                Set<String> ok = new HashSet<>(national.pushEvents(recs));
                Instant now = Instant.now();
                tx.executeWithoutResult(t -> en.getValue().stream().filter(e -> ok.contains(e.getEventId())).forEach(e -> {
                    AnswerEvent fresh = events.findById(e.getId()).orElseThrow();
                    fresh.setCloudSyncedAt(now);
                    events.save(fresh);
                }));
                sentEvents += ok.size();
                nodes.recordSync(centre, null);
            } catch (RuntimeException ex) {
                nodes.recordSync(centre, "National server unreachable: " + ex.getMessage());
                blocked.add(centre);
            }
        }
        for (Snapshot s : snapshots.findByCloudSyncedAtIsNullOrderByIdAsc()) {
            ExamSession x = sessionById.computeIfAbsent(s.getSessionId(), id -> sessions.findById(id).orElseThrow());
            if (!nodes.linkUp(x.getCentreCode())) {
                blocked.add(x.getCentreCode());
                continue;
            }
            // a submission is forwarded only after every answer event of the session has reached the national server
            if (events.countBySessionIdAndCloudSyncedAtIsNull(x.getId()) > 0) continue;
            Checkin c = checkins.findById(x.getCheckinId()).orElseThrow();
            try {
                boolean ok = national.pushSubmission(new NationalLink.SubmissionRecord(x.getSessionRef(), x.getCentreCode(), c.getExamCode(),
                        c.getNeid(), s.getFinalSeq(), s.getSnapshotJson(), s.getSha256()));
                if (ok) {
                    tx.executeWithoutResult(t -> {
                        Snapshot fresh = snapshots.findById(s.getId()).orElseThrow();
                        fresh.setCloudSyncedAt(Instant.now());
                        snapshots.save(fresh);
                    });
                    audit.recordAs("SYSTEM", "EDGE-" + x.getCentreCode(), "CBT_SUBMISSION_SYNCED", "CBT_SESSION", x.getSessionRef(), "sha256=" + s.getSha256());
                    sentSubs++;
                }
                nodes.recordSync(x.getCentreCode(), null);
            } catch (RuntimeException ex) {
                nodes.recordSync(x.getCentreCode(), "National server unreachable: " + ex.getMessage());
            }
        }
        return new SyncResult(sentEvents, sentSubs, new ArrayList<>(blocked));
    }

    public Map<String, Long> pendingByCentre() {
        Map<String, Long> m = new HashMap<>();
        Map<Long, String> centreOf = sessions.findAll().stream().collect(Collectors.toMap(ExamSession::getId, ExamSession::getCentreCode));
        events.findTop500ByCloudSyncedAtIsNullOrderByIdAsc().forEach(e -> m.merge(centreOf.get(e.getSessionId()), 1L, Long::sum));
        return m;
    }
}
