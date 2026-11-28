package org.noep.sa3.delivery.edge;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Receives answer-change events from candidate terminals. Every event carries a unique id and a per-session
 * sequence number assigned by the terminal: a repeated event is acknowledged again without effect, and an
 * event older than the stored answer for its question is logged but never overwrites it.
 */
@Service
@RequiredArgsConstructor
public class AnswerService {

    /** Events in flight when the deadline passes are still accepted for this long. */
    public static final Duration GRACE = Duration.ofSeconds(30);
    public static final int MAX_ANSWER_CHARS = 20_000;

    private final ExamSessionRepository sessions;
    private final AnswerRepository answers;
    private final AnswerEventRepository events;
    private final BundleStore bundles;
    private final AnswerCodec codec;
    private final SessionService sessionService;

    public record Event(String eventId, long seq, String questionKey, JsonNode answer, boolean marked, Instant clientTime) {}

    public record Result(List<String> acked, List<String> stale, long lastSeq, long cloudSyncedThrough, Instant serverNow, Instant endsAt) {}

    @Transactional
    public Result record(String sessionRef, Long candidateId, List<Event> batch) {
        ExamSession x = sessions.lockById(sessionService.mine(sessionRef, candidateId).getId()).orElseThrow();
        Instant now = Instant.now();
        if (batch == null || batch.isEmpty() || batch.size() > 500) throw ApiException.badRequest("INVALID_BATCH", "Send 1–500 events");
        List<String> acked = new ArrayList<>(), stale = new ArrayList<>(), fresh = new ArrayList<>();
        for (Event e : batch) {
            if (e.eventId() == null || !e.eventId().matches("[A-Za-z0-9-]{8,64}")) throw ApiException.badRequest("INVALID_EVENT_ID", "Invalid event id");
            Optional<AnswerEvent> dup = events.findByEventId(e.eventId());
            if (dup.isPresent()) {
                if (!dup.get().getSessionId().equals(x.getId())) throw ApiException.conflict("EVENT_ID_REUSED", "Event id belongs to another session");
                acked.add(e.eventId());                       // duplicate delivery: already stored
                if (!dup.get().isApplied()) stale.add(e.eventId());
            } else {
                fresh.add(e.eventId());
            }
        }
        if (!fresh.isEmpty()) {
            if (SessionService.SUBMITTED.equals(x.getStatus())) {
                throw ApiException.conflict("SESSION_SUBMITTED", "The examination has been submitted; answers can no longer change");
            }
            if (!SessionService.IN_PROGRESS.equals(x.getStatus())) throw ApiException.conflict("SESSION_NOT_STARTED", "Start the examination first");
            if (now.isAfter(x.getEndsAt().plus(GRACE))) throw ApiException.conflict("EXAM_TIME_OVER", "The examination time is over");
        }
        java.util.Set<String> validKeys = fresh.isEmpty() ? java.util.Set.of() : bundles.open(x.getBundleRef(), now).questionKeys();
        for (Event e : batch) {
            if (!fresh.contains(e.eventId())) continue;
            if (e.seq() < 1) throw ApiException.badRequest("INVALID_SEQ", "Sequence numbers start at 1");
            if (!validKeys.contains(e.questionKey())) throw ApiException.badRequest("UNKNOWN_QUESTION", "Question " + e.questionKey() + " is not in this paper");
            if (e.answer() != null && e.answer().toString().length() > MAX_ANSWER_CHARS) throw ApiException.badRequest("ANSWER_TOO_LONG", "Answer too long");
            AnswerEvent ev = new AnswerEvent();
            ev.setEventId(e.eventId());
            ev.setSessionId(x.getId());
            ev.setSeq(e.seq());
            ev.setQuestionKey(e.questionKey());
            ev.setAnswerEnc(codec.seal(x, e.questionKey(), e.answer()));
            ev.setMarked(e.marked());
            ev.setClientTime(e.clientTime());
            ev.setReceivedAt(now);
            Answer cur = answers.findBySessionIdAndQuestionKey(x.getId(), e.questionKey()).orElse(null);
            boolean apply = cur == null || e.seq() > cur.getSeq();
            ev.setApplied(apply);
            try {
                events.saveAndFlush(ev);
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                throw ApiException.conflict("SEQ_CONFLICT", "Sequence " + e.seq() + " was already used by a different event");
            }
            if (apply) {
                if (cur == null) {
                    cur = new Answer();
                    cur.setSessionId(x.getId());
                    cur.setQuestionKey(e.questionKey());
                }
                cur.setAnswerEnc(ev.getAnswerEnc());
                cur.setMarked(e.marked());
                cur.setSeq(e.seq());
                cur.setEventId(e.eventId());
                cur.setUpdatedAt(now);
                answers.save(cur);
            } else {
                stale.add(e.eventId());
            }
            x.setLastSeq(Math.max(x.getLastSeq(), e.seq()));
            acked.add(e.eventId());
        }
        x.setLastSeenAt(now);
        return new Result(acked, stale, x.getLastSeq(), sessionService.cloudSyncedThrough(x), now, x.getEndsAt());
    }

    /** Plain answers of a session (decrypted), for its snapshot. */
    public Map<String, Answer> current(ExamSession x) {
        Map<String, Answer> m = new java.util.LinkedHashMap<>();
        answers.findBySessionIdOrderByQuestionKeyAsc(x.getId()).forEach(a -> m.put(a.getQuestionKey(), a));
        return m;
    }
}
