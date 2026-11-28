package org.noep.sa3.delivery.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa3.delivery.edge.*;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Candidate terminal API (served by the centre edge server). */
@Tag(name = "SA3 – candidate examination")
@RestController
@RequestMapping("/api/candidates/me/cbt")
@RequiredArgsConstructor
public class CandidateExamController {

    private final SessionService sessions;
    private final AnswerService answers;
    private final SubmissionService submissions;
    private final MonitoringService monitoring;

    public record EventIn(String eventId, long seq, String questionKey, JsonNode answer, boolean marked, Instant clientTime) {}

    public record EventBatch(List<EventIn> events) {}

    public record SubmitRequest(Long lastSeq) {}

    public record ActivityIn(String type, String description) {}

    @GetMapping("/exams")
    public List<SessionService.ExamCard> exams() {
        return sessions.myExams(CurrentPrincipal.candidateId());
    }

    @GetMapping("/sessions/{ref}")
    public SessionService.SessionView open(@PathVariable String ref) {
        return sessions.open(ref, CurrentPrincipal.candidateId());
    }

    @PostMapping("/sessions/{ref}/start")
    public SessionService.SessionView start(@PathVariable String ref) {
        return sessions.start(ref, CurrentPrincipal.candidateId());
    }

    @PostMapping("/sessions/{ref}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String ref) {
        return sessions.heartbeat(ref, CurrentPrincipal.candidateId());
    }

    @PostMapping("/sessions/{ref}/events")
    public AnswerService.Result events(@PathVariable String ref, @RequestBody EventBatch b) {
        return answers.record(ref, CurrentPrincipal.candidateId(), b.events() == null ? null : b.events().stream()
                .map(e -> new AnswerService.Event(e.eventId(), e.seq(), e.questionKey(), e.answer(), e.marked(), e.clientTime())).toList());
    }

    @PostMapping("/sessions/{ref}/submit")
    public SubmissionService.Receipt submit(@PathVariable String ref, @RequestBody(required = false) SubmitRequest r) {
        return submissions.submit(ref, CurrentPrincipal.candidateId(), r == null ? null : r.lastSeq());
    }

    @PostMapping("/sessions/{ref}/time-up")
    public SubmissionService.Receipt timeUp(@PathVariable String ref) {
        return submissions.timeUp(ref, CurrentPrincipal.candidateId());
    }

    @GetMapping("/sessions/{ref}/receipt")
    public SubmissionService.Receipt receipt(@PathVariable String ref) {
        return submissions.receipt(ref, CurrentPrincipal.candidateId());
    }

    @PostMapping("/sessions/{ref}/activity")
    public Map<String, String> activity(@PathVariable String ref, @RequestBody ActivityIn a) {
        monitoring.terminalEvent(ref, CurrentPrincipal.candidateId(), a.type(), a.description());
        return Map.of("status", "RECORDED");
    }
}
