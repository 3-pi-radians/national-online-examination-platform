package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Invigilator dashboard and minimal proctoring. Terminal events (tab switch, leaving full screen) and invigilator
 * reports are recorded as warnings only: nothing here disqualifies a candidate, and no answers or answer keys
 * are shown to invigilators.
 */
@Service
@RequiredArgsConstructor
public class MonitoringService {

    public static final List<String> TERMINAL_EVENTS = List.of("TAB_HIDDEN", "FULLSCREEN_EXIT");
    public static final List<String> INCIDENT_KINDS = List.of("INCIDENT", "TECHNICAL", "ASSISTANCE");

    private final AdmitCardApi sa1;
    private final CheckinRepository checkins;
    private final ExamSessionRepository sessions;
    private final AnswerRepository answers;
    private final AnswerEventRepository events;
    private final SnapshotRepository snapshots;
    private final ProctorEventRepository proctor;
    private final IncidentRepository incidents;
    private final EdgeNodeRepository nodes;
    private final SessionService sessionService;
    private final DeliveryConfigService rules;
    private final CentreAccess access;
    private final AuditService audit;

    public record Row(String candidateName, String neid, String applicationNo, String admitCardNo, String examCode, String shiftCode,
                      Instant shiftStartsAt, String seat, boolean checkedIn, Instant checkedInAt, boolean late, String identity,
                      String sessionRef, String status, Instant startedAt, Instant endsAt, Long remainingSeconds, int answered,
                      Instant lastSavedAt, long pendingSync, Instant submittedAt, String submitMode, String cloudStatus, int warnings) {}

    public record EventView(Long id, String sessionRef, String candidateName, String seat, String type, String description, String source,
                            Instant at) {}

    public record IncidentView(Long id, String kind, String description, String status, String sessionRef, String candidateName,
                               String reportedBy, Instant reportedAt, String resolvedBy, String resolution) {}

    public record Dashboard(String centreCode, String centreName, String city, boolean cloudLinkUp, Instant lastSyncAt, String lastSyncError,
                            long pendingEvents, long pendingSubmissions, Instant serverNow, List<String> exams, List<Row> candidates,
                            List<EventView> warnings, List<IncidentView> incidents, Map<String, Long> counts) {}

    @Transactional(readOnly = true)
    public Dashboard dashboard(String centreCode, String examCode) {
        access.require(centreCode);
        AdmitCardApi.Centre centre = sa1.centres().stream().filter(c -> c.centreCode().equals(centreCode)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Centre"));
        Instant now = Instant.now();
        List<AdmitCardApi.SeatAllocation> roster = sa1.roster(centreCode, null);
        Map<String, Checkin> byAlloc = new HashMap<>();
        checkins.findByCentreCodeOrderByCheckedInAtDesc(centreCode).forEach(c -> byAlloc.put(c.getAllocationRef(), c));
        // examinations at this centre, the one whose shift is closest to now first
        Map<String, Long> closeness = new HashMap<>();
        roster.forEach(r -> closeness.merge(r.examCode(), Math.abs(Duration.between(now, r.shiftStartsAt()).getSeconds()), Math::min));
        byAlloc.values().forEach(c -> closeness.merge(c.getExamCode(), Math.abs(Duration.between(now, c.getShiftStartsAt()).getSeconds()), Math::min));
        List<String> exams = closeness.entrySet().stream().sorted(Map.Entry.comparingByValue()).map(Map.Entry::getKey).toList();
        String exam = examCode != null ? examCode : exams.isEmpty() ? null : exams.get(0);
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AdmitCardApi.SeatAllocation s : roster) {
            if (exam != null && !exam.equals(s.examCode())) continue;
            seen.add(s.allocationRef());
            rows.add(row(s.candidateName(), s.neid(), s.applicationNumber(), s.admitCardNo(), s.examCode(), s.shiftCode(), s.shiftStartsAt(),
                    s.seatLabel(), byAlloc.get(s.allocationRef()), now));
        }
        byAlloc.values().stream().filter(c -> !seen.contains(c.getAllocationRef()) && (exam == null || exam.equals(c.getExamCode())))
                .forEach(c -> rows.add(row(c.getCandidateName(), c.getNeid(), c.getApplicationNo(), c.getAdmitCardNo(), c.getExamCode(),
                        c.getShiftCode(), c.getShiftStartsAt(), c.getSeatLabel(), c, now)));
        rows.sort(Comparator.comparing(Row::shiftStartsAt).thenComparing(Row::seat));

        List<ExamSession> centreSessions = sessions.findByCentreCode(centreCode);
        Map<Long, ExamSession> sById = centreSessions.stream().collect(Collectors.toMap(ExamSession::getId, s -> s));
        // warnings belong to the examination being viewed
        Set<Long> examSessionIds = centreSessions.stream().filter(s -> exam == null || exam.equals(s.getExamCode()))
                .map(ExamSession::getId).collect(Collectors.toSet());
        Map<Long, Checkin> cBySession = new HashMap<>();
        centreSessions.forEach(s -> checkins.findById(s.getCheckinId()).ifPresent(c -> cBySession.put(s.getId(), c)));
        List<EventView> warnings = examSessionIds.isEmpty() ? List.of() : proctor.findBySessionIdInOrderByOccurredAtDesc(examSessionIds).stream()
                .limit(100).map(p -> new EventView(p.getId(), sById.get(p.getSessionId()).getSessionRef(), cBySession.get(p.getSessionId()).getCandidateName(),
                        cBySession.get(p.getSessionId()).getSeatLabel(), p.getEventType(), p.getDescription(), p.getSource(), p.getOccurredAt())).toList();
        List<IncidentView> inc = incidents.findByCentreCodeOrderByReportedAtDesc(centreCode).stream().map(i -> {
            ExamSession s = i.getSessionId() == null ? null : sById.get(i.getSessionId());
            Checkin c = s == null ? null : cBySession.get(s.getId());
            return new IncidentView(i.getId(), i.getKind(), i.getDescription(), i.getStatus(), s == null ? null : s.getSessionRef(),
                    c == null ? null : c.getCandidateName(), i.getReportedBy(), i.getReportedAt(), i.getResolvedBy(), i.getResolution());
        }).toList();
        EdgeNode n = nodes.findById(centreCode).orElse(null);
        long pendingEvents = centreSessions.stream().mapToLong(s -> events.countBySessionIdAndCloudSyncedAtIsNull(s.getId())).sum();
        long pendingSubs = centreSessions.stream().filter(s -> snapshots.findBySessionId(s.getId()).map(x -> x.getCloudSyncedAt() == null).orElse(false)).count();
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("expected", (long) rows.size());
        counts.put("checkedIn", rows.stream().filter(Row::checkedIn).count());
        counts.put("inProgress", rows.stream().filter(r -> "IN_PROGRESS".equals(r.status()) || "INTERRUPTED".equals(r.status())).count());
        counts.put("submitted", rows.stream().filter(r -> "SUBMITTED".equals(r.status())).count());
        return new Dashboard(centreCode, centre.name(), centre.city(), n == null || n.isCloudLinkUp(), n == null ? null : n.getLastSyncAt(),
                n == null ? null : n.getLastSyncError(), pendingEvents, pendingSubs, now, exams, rows, warnings, inc, counts);
    }

    private Row row(String name, String neid, String appNo, String card, String exam, String shift, Instant starts, String seat, Checkin c, Instant now) {
        if (c == null) {
            return new Row(name, neid, appNo, card, exam, shift, starts, seat, false, null, false, null, null, "NOT_CHECKED_IN", null, null, null,
                    0, null, 0, null, null, null, 0);
        }
        ExamSession s = sessions.findByCheckinId(c.getId()).orElseThrow();
        List<Answer> as = answers.findBySessionIdOrderByQuestionKeyAsc(s.getId());
        int answered = (int) as.stream().filter(a -> a.getAnswerEnc() != null).count();
        Instant lastSaved = as.stream().map(Answer::getUpdatedAt).max(Comparator.naturalOrder()).orElse(null);
        Long remaining = "SUBMITTED".equals(s.getStatus()) ? null : Math.max(0, Duration.between(now, s.getEndsAt()).getSeconds());
        String cloud = snapshots.findBySessionId(s.getId()).map(x -> x.getCloudSyncedAt() == null ? "PENDING" : "SYNCED").orElse(null);
        int warns = proctor.findBySessionIdOrderByOccurredAtDesc(s.getId()).size();
        return new Row(name, neid, appNo, card, exam, shift, starts, seat, true, c.getCheckedInAt(), c.isLate(), c.getIdentityMethod(),
                s.getSessionRef(), sessionService.displayStatus(s, now), s.getStartedAt(), s.getEndsAt(), remaining, answered, lastSaved,
                events.countBySessionIdAndCloudSyncedAtIsNull(s.getId()), s.getSubmittedAt(), s.getSubmitMode(), cloud, warns);
    }

    /** Terminal-side warning (tab switch, full screen exit). Ignored when proctoring is off for the exam. */
    @Transactional
    public void terminalEvent(String sessionRef, Long candidateId, String type, String description) {
        ExamSession s = sessionService.mine(sessionRef, candidateId);
        if (!TERMINAL_EVENTS.contains(type)) throw ApiException.badRequest("UNKNOWN_EVENT", "Unknown activity type");
        if (!rules.rules(s.getExamCode()).proctoringEnabled() || SessionService.SUBMITTED.equals(s.getStatus())) return;
        save(s, type, description, "TERMINAL");
    }

    @Transactional
    public IncidentView report(String centreCode, String sessionRef, String kind, String description) {
        access.require(centreCode);
        if (!INCIDENT_KINDS.contains(kind)) throw ApiException.badRequest("UNKNOWN_KIND", "Choose incident, technical problem or assistance");
        if (description == null || description.isBlank() || description.length() > 500) throw ApiException.badRequest("DESCRIPTION_REQUIRED", "Describe what happened (max 500 characters)");
        ExamSession s = null;
        if (sessionRef != null && !sessionRef.isBlank()) {
            s = sessions.findBySessionRef(sessionRef).orElseThrow(() -> ApiException.notFound("Session"));
            if (!s.getCentreCode().equals(centreCode)) throw ApiException.badRequest("WRONG_CENTRE", "The session belongs to another centre");
        }
        Incident i = new Incident();
        i.setCentreCode(centreCode);
        i.setSessionId(s == null ? null : s.getId());
        i.setKind(kind);
        i.setDescription(description.trim());
        i.setStatus("OPEN");
        i.setReportedBy(CurrentPrincipal.require().displayName());
        i.setReportedAt(Instant.now());
        incidents.save(i);
        if (s != null && "INCIDENT".equals(kind)) save(s, "INVIGILATOR_REPORT", description.trim(), "INVIGILATOR");
        audit.record("CBT_INCIDENT_" + kind, "CBT_CENTRE", centreCode, (s == null ? "" : "session=" + s.getSessionRef() + " ") + description.trim());
        return new IncidentView(i.getId(), kind, i.getDescription(), "OPEN", sessionRef, null, i.getReportedBy(), i.getReportedAt(), null, null);
    }

    @Transactional
    public void resolve(Long incidentId, String resolution) {
        Incident i = incidents.findById(incidentId).orElseThrow(() -> ApiException.notFound("Incident"));
        access.require(i.getCentreCode());
        if (!"OPEN".equals(i.getStatus())) throw ApiException.conflict("ALREADY_RESOLVED", "The incident is already resolved");
        if (resolution == null || resolution.isBlank()) throw ApiException.badRequest("RESOLUTION_REQUIRED", "Describe how it was resolved");
        i.setStatus("RESOLVED");
        i.setResolvedBy(CurrentPrincipal.require().displayName());
        i.setResolvedAt(Instant.now());
        i.setResolution(resolution.trim());
        audit.record("CBT_INCIDENT_RESOLVED", "CBT_CENTRE", i.getCentreCode(), "incident=" + incidentId);
    }

    private void save(ExamSession s, String type, String description, String source) {
        ProctorEvent p = new ProctorEvent();
        p.setSessionId(s.getId());
        p.setCandidateId(s.getCandidateId());
        p.setEventType(type);
        p.setDescription(description == null ? null : description.substring(0, Math.min(300, description.length())));
        p.setSource(source);
        p.setOccurredAt(Instant.now());
        proctor.save(p);
    }
}
