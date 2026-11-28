package org.noep.sa3.delivery.edge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Candidate exam sessions: NOT_STARTED (checked in) → READY (paper released) → IN_PROGRESS → SUBMITTED.
 * Times come from the schedule and the edge server's clock, never from the candidate's device. A session that has
 * not been heard from for {@link #INTERRUPTED_AFTER} is shown as interrupted and can be resumed.
 */
@Service
@RequiredArgsConstructor
public class SessionService {

    public static final String NOT_STARTED = "NOT_STARTED", READY = "READY", IN_PROGRESS = "IN_PROGRESS", SUBMITTED = "SUBMITTED";
    public static final Duration INTERRUPTED_AFTER = Duration.ofSeconds(45);

    private final ExamSessionRepository sessions;
    private final CheckinRepository checkins;
    private final AnswerRepository answers;
    private final AnswerEventRepository events;
    private final SnapshotRepository snapshots;
    private final BundleStore bundles;
    private final DeliveryConfigService rules;
    private final AdmitCardApi sa1;
    private final AnswerCodec codec;
    private final AuditService audit;
    private final ObjectMapper json;

    public record ExamCard(String examCode, String examName, String centreName, String centreCity, String seat, String shiftCode,
                           Instant startsAt, Instant endsAt, String stage, String sessionRef, String message, Instant serverNow) {}

    public record SavedAnswer(String questionKey, JsonNode answer, boolean marked, long seq) {}

    public record SessionView(String sessionRef, String status, String displayStatus, String examCode, String examName, String candidateName,
                              String neid, String seat, String centreCode, String shiftCode, Instant startsAt, Instant endsAt,
                              int extraMinutes, Instant serverNow, boolean paperAvailable, String waitingFor, boolean canStart,
                              Instant startClosesAt, boolean proctoring, JsonNode instructions, JsonNode paper, List<SavedAnswer> answers,
                              long lastSeq, long cloudSyncedThrough, Instant submittedAt, String submitMode, Long finalSeq,
                              String snapshotHash, String cloudStatus) {}

    /** The candidate's examinations with today's state (from SA1 allocations and local check-ins). */
    @Transactional(readOnly = true)
    public List<ExamCard> myExams(Long candidateId) {
        Instant now = Instant.now();
        List<ExamCard> out = new ArrayList<>();
        Map<String, Checkin> byAllocation = new HashMap<>();
        checkins.findByCandidateId(candidateId).forEach(c -> byAllocation.put(c.getAllocationRef(), c));
        for (AdmitCardApi.SeatAllocation s : sa1.forCandidate(candidateId)) {
            Instant ends = s.shiftStartsAt().plus(Duration.ofMinutes(s.durationMinutes()));
            Checkin c = byAllocation.remove(s.allocationRef());
            if (c == null) {
                out.add(new ExamCard(s.examCode(), s.examName(), s.centreName(), s.centreCity(), s.seatLabel(), s.shiftCode(), s.shiftStartsAt(),
                        ends, now.isAfter(ends) ? "MISSED" : "NOT_CHECKED_IN", null,
                        now.isAfter(ends) ? "The exam has ended" : "Check in at the centre gate with your admit card", now));
            } else {
                out.add(card(c, now));
            }
        }
        byAllocation.values().forEach(c -> out.add(card(c, now)));      // allocation later changed in SA1: keep the local record
        out.sort(Comparator.comparing(ExamCard::startsAt));
        return out;
    }

    private ExamCard card(Checkin c, Instant now) {
        ExamSession x = sessions.findByCheckinId(c.getId()).orElseThrow();
        String stage = displayStatus(x, now);
        String msg = switch (x.getStatus()) {
            case SUBMITTED -> "Submitted " + x.getSubmittedAt();
            case IN_PROGRESS -> "In progress – resume on your terminal";
            default -> "Checked in at " + c.getCheckedInAt();
        };
        return new ExamCard(c.getExamCode(), c.getExamName(), c.getCentreCode(), c.getCentreCity(), c.getSeatLabel(), c.getShiftCode(),
                x.getStartsAt(), x.getEndsAt(), stage, x.getSessionRef(), msg, now);
    }

    /** Session for the candidate's terminal; includes the paper and saved answers once the exam has started. */
    @Transactional
    public SessionView open(String sessionRef, Long candidateId) {
        ExamSession x = mine(sessionRef, candidateId);
        Instant now = Instant.now();
        Checkin c = checkins.findById(x.getCheckinId()).orElseThrow();
        Optional<PaperBundle> b = bundles.bundleFor(c.getExamCode(), c.getCentreCity(), c.getShiftCode());
        String waiting = bundles.unavailableReason(b, now);
        if (NOT_STARTED.equals(x.getStatus()) && waiting == null) {
            x.setStatus(READY);
            x.setBundleRef(b.get().getBundleRef());
        }
        boolean withPaper = IN_PROGRESS.equals(x.getStatus());
        return view(x, c, b, waiting, now, withPaper);
    }

    @Transactional
    public SessionView start(String sessionRef, Long candidateId) {
        ExamSession x = sessions.lockById(mine(sessionRef, candidateId).getId()).orElseThrow();
        Instant now = Instant.now();
        Checkin c = checkins.findById(x.getCheckinId()).orElseThrow();
        if (SUBMITTED.equals(x.getStatus())) throw ApiException.conflict("SESSION_SUBMITTED", "This examination has already been submitted");
        if (!now.isBefore(x.getEndsAt())) throw ApiException.conflict("EXAM_TIME_OVER", "The examination time is over");
        Optional<PaperBundle> b = bundles.bundleFor(c.getExamCode(), c.getCentreCity(), c.getShiftCode());
        String waiting = bundles.unavailableReason(b, now);
        if (waiting != null) throw ApiException.conflict("PAPER_NOT_RELEASED", waiting);
        if (IN_PROGRESS.equals(x.getStatus())) {
            x.setResumeCount(x.getResumeCount() + 1);
            audit.record("CBT_SESSION_RESUMED", "CBT_SESSION", x.getSessionRef(), "resume=" + x.getResumeCount());
        } else {
            Instant closes = startCloses(x);
            if (now.isAfter(closes)) throw ApiException.conflict("START_WINDOW_CLOSED", "The examination could only be started until " + closes);
            x.setStatus(IN_PROGRESS);
            x.setStartedAt(now);
            x.setBundleRef(b.get().getBundleRef());
            audit.record("CBT_SESSION_STARTED", "CBT_SESSION", x.getSessionRef(), "bundle=" + x.getBundleRef());
        }
        x.setLastSeenAt(now);
        return view(x, c, b, null, now, true);
    }

    /** Terminal heartbeat: keeps the session marked live and returns the authoritative clock. */
    @Transactional
    public Map<String, Object> heartbeat(String sessionRef, Long candidateId) {
        ExamSession x = mine(sessionRef, candidateId);
        Instant now = Instant.now();
        if (IN_PROGRESS.equals(x.getStatus())) x.setLastSeenAt(now);
        return Map.of("serverNow", now, "endsAt", x.getEndsAt(), "status", x.getStatus(), "lastSeq", x.getLastSeq(),
                "cloudSyncedThrough", cloudSyncedThrough(x));
    }

    @Transactional
    public void grantExtraTime(String sessionRef, int minutes, String reason) {
        if (minutes < 1 || minutes > 120) throw ApiException.badRequest("INVALID_EXTRA_TIME", "Extra time must be 1–120 minutes");
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
        ExamSession x = sessions.findBySessionRef(sessionRef).orElseThrow(() -> ApiException.notFound("Session"));
        x = sessions.lockById(x.getId()).orElseThrow();
        if (SUBMITTED.equals(x.getStatus())) throw ApiException.conflict("SESSION_SUBMITTED", "The session is already submitted");
        x.setExtraMinutes(x.getExtraMinutes() + minutes);
        x.setEndsAt(x.getEndsAt().plus(Duration.ofMinutes(minutes)));
        audit.record("CBT_EXTRA_TIME", "CBT_SESSION", sessionRef, "+" + minutes + "m reason=" + reason);
    }

    public Instant startCloses(ExamSession x) {
        return x.getStartsAt().plus(Duration.ofMinutes(rules.rules(x.getExamCode()).lateEntryMinutes()));
    }

    public String displayStatus(ExamSession x, Instant now) {
        if (IN_PROGRESS.equals(x.getStatus()) && x.getLastSeenAt() != null && x.getLastSeenAt().plus(INTERRUPTED_AFTER).isBefore(now)) {
            return "INTERRUPTED";
        }
        return x.getStatus();
    }

    /** Highest sequence number up to which every answer event has reached the national server. */
    public long cloudSyncedThrough(ExamSession x) {
        Long firstPending = events.minUnsyncedSeq(x.getId());
        return firstPending == null ? x.getLastSeq() : firstPending - 1;
    }

    ExamSession mine(String sessionRef, Long candidateId) {
        ExamSession x = sessions.findBySessionRef(sessionRef).orElseThrow(() -> ApiException.notFound("Exam session"));
        if (!x.getCandidateId().equals(candidateId)) throw ApiException.notFound("Exam session");
        return x;
    }

    private SessionView view(ExamSession x, Checkin c, Optional<PaperBundle> b, String waiting, Instant now, boolean withPaper) {
        JsonNode paper = null, instructions = null;
        List<SavedAnswer> saved = List.of();
        if (b.isPresent()) {
            JsonNode m = bundles.manifest(b.get());
            instructions = json.createObjectNode().put("paperRef", m.path("paperRef").asText()).put("durationMinutes", c.getDurationMinutes());
        }
        if (withPaper && x.getBundleRef() != null) {
            BundleStore.ReleasedPaper rp = bundles.open(x.getBundleRef(), now);
            paper = rp.paper();
            saved = answers.findBySessionIdOrderByQuestionKeyAsc(x.getId()).stream()
                    .map(a -> new SavedAnswer(a.getQuestionKey(), codec.open(x, a.getQuestionKey(), a.getAnswerEnc()), a.isMarked(), a.getSeq())).toList();
        }
        Optional<Snapshot> snap = snapshots.findBySessionId(x.getId());
        boolean canStart = waiting == null && !SUBMITTED.equals(x.getStatus()) && now.isBefore(x.getEndsAt())
                && (IN_PROGRESS.equals(x.getStatus()) || !now.isAfter(startCloses(x)));
        return new SessionView(x.getSessionRef(), x.getStatus(), displayStatus(x, now), c.getExamCode(), c.getExamName(), c.getCandidateName(),
                c.getNeid(), c.getSeatLabel(), c.getCentreCode(), c.getShiftCode(), x.getStartsAt(), x.getEndsAt(), x.getExtraMinutes(), now,
                waiting == null, waiting, canStart, startCloses(x), rules.rules(c.getExamCode()).proctoringEnabled(), instructions, paper, saved,
                x.getLastSeq(), cloudSyncedThrough(x), x.getSubmittedAt(), x.getSubmitMode(), x.getFinalSeq(),
                snap.map(Snapshot::getSha256).orElse(null),
                snap.map(s -> s.getCloudSyncedAt() == null ? "PENDING" : "SYNCED").orElse(null));
    }
}
