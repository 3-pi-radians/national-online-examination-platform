package org.noep.sa1.allocation;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.sa1.application.ApplicationStatus;
import org.noep.sa1.application.CityPreference;
import org.noep.sa1.application.ExamApplication;
import org.noep.sa1.application.ExamApplicationRepository;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.centre.*;
import org.noep.sa1.examconfig.ExamCity;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExamShift;
import org.noep.sa1.examconfig.Examination;
import org.noep.sa1.notification.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Allocation workflow for one examination:
 * <pre>
 *   preview  – runs the engine on current data and stores the proposed result (nothing is reserved)
 *   confirm  – re-runs the engine under the exam lock; if the result differs from the preview the preview is stale
 *              and is rejected, otherwise allocations, admit cards and the pending queue are written. Idempotent.
 *   manual   – assign / reassign / cancel one candidate, under the same lock.
 * </pre>
 * Seats are reserved per lab and shift; a seat already used in an overlapping shift of another examination is
 * treated as occupied, so a lab is never double-booked.
 */
@Service
@RequiredArgsConstructor
public class AllocationService {

    public static final String ACTIVE = "ACTIVE";

    private final ExamApplicationRepository applications;
    private final CandidateRepository candidates;
    private final ExamCentreRepository centres;
    private final CentreLabRepository labs;
    private final CentreAllocationRepository allocations;
    private final AllocationRunRepository runs;
    private final AllocationRunLineRepository runLines;
    private final PendingAllocationRepository pending;
    private final ExamLockRepository examLock;
    private final ExamConfigService exams;
    private final AdmitCardService admitCards;
    private final NotificationService notifications;
    private final AuditService audit;
    private final EntityManager em;
    private final ObjectMapper json;

    public record RunLineView(Long applicationId, String applicationNumber, String candidateName, String outcome, Integer preferenceRank,
                              String city, String centreCode, String centreName, String labCode, String shiftCode, Integer seatNo,
                              Integer distanceKm, String reason) {}

    public record RunView(Long id, String runRef, Long examId, String status, boolean useFallback, Map<String, Object> summary,
                          String createdBy, Instant createdAt, String confirmedBy, Instant confirmedAt, List<RunLineView> lines) {}

    public record ManualRequest(Long applicationId, Long centreId, Long shiftId, String reason) {}

    public record ReassignRequest(Long centreId, Long shiftId, String reason) {}

    // ------------------------------------------------------------------ preview / confirm

    @Transactional
    public RunView preview(Long examId, boolean useFallback) {
        Examination exam = exams.requireExam(examId);
        Computation comp = compute(exam, useFallback);
        AllocationRun r = new AllocationRun();
        r.setRunRef(Refs.prefixed("RUN", 8));
        r.setExamId(examId);
        r.setStatus("PREVIEW");
        r.setUseFallback(useFallback);
        r.setResultHash(comp.hash());
        r.setSummaryJson(write(summary(comp.results(), comp.excluded())));
        r.setCreatedBy(actor());
        r.setCreatedAt(Instant.now());
        r = runs.save(r);
        for (AllocationEngine.Result res : comp.results()) {
            AllocationRunLine l = new AllocationRunLine();
            l.setRunId(r.getId());
            l.setApplicationId(res.applicationId());
            l.setOutcome(res.outcome());
            l.setPreferenceRank(res.preferenceRank());
            l.setCity(res.city());
            l.setCentreId(res.centreId());
            l.setLabId(res.labId());
            l.setShiftId(res.shiftId());
            l.setSeatNo(res.seatNo());
            l.setDistanceKm(res.distanceKm());
            l.setReason(res.reasonCode() == null ? res.reason() : res.reasonCode() + ": " + res.reason());
            runLines.save(l);
        }
        audit.record("ALLOCATION_PREVIEWED", "ALLOCATION_RUN", r.getRunRef(), "exam=" + exam.getCode() + " fallback=" + useFallback
                + " candidates=" + comp.results().size());
        return view(r, true);
    }

    @Transactional(noRollbackFor = ApiException.class)   // a stale preview is marked DISCARDED before the error
    public RunView confirm(String runRef) {
        AllocationRun probe = runs.findByRunRef(runRef).orElseThrow(() -> ApiException.notFound("Allocation run"));
        examLock.lock(probe.getExamId());
        AllocationRun r = probe;
        em.refresh(r);                       // re-read after waiting for the lock: another request may have confirmed it
        if ("COMPLETED".equals(r.getStatus())) return view(r, true);          // idempotent repeat
        if (!"PREVIEW".equals(r.getStatus())) {
            throw ApiException.conflict("RUN_NOT_CONFIRMABLE", "This preview was " + r.getStatus().toLowerCase() + "; generate a new preview");
        }
        Examination exam = exams.requireExam(r.getExamId());
        Computation now = compute(exam, r.isUseFallback());
        if (!now.hash().equals(r.getResultHash())) {
            r.setStatus("DISCARDED");
            throw ApiException.conflict("STALE_PREVIEW",
                    "Centres, seats or applications changed after this preview was generated; generate a new preview");
        }
        int allocated = 0;
        for (AllocationEngine.Result res : now.results()) {
            if (AllocationEngine.PENDING.equals(res.outcome())) {
                openPending(res.applicationId(), r.getExamId(), res.reasonCode(), res.reason(), r.getId());
            } else {
                CentreAllocation a = create(res.applicationId(), exam, res.centreId(), res.labId(), res.shiftId(), res.seatNo(),
                        res.preferenceRank(), AllocationEngine.FALLBACK.equals(res.outcome()) ? "FALLBACK" : "AUTO", res.reason(), r.getId());
                AdmitCard card = admitCards.issue(a);
                notifyAllocated(a, card, exam);
                allocated++;
            }
        }
        r.setStatus("COMPLETED");
        r.setConfirmedBy(actor());
        r.setConfirmedAt(Instant.now());
        runs.findByExamIdOrderByIdDesc(r.getExamId()).stream()
                .filter(o -> "PREVIEW".equals(o.getStatus()) && !o.getId().equals(r.getId()))
                .forEach(o -> o.setStatus("DISCARDED"));
        audit.record("ALLOCATION_CONFIRMED", "ALLOCATION_RUN", r.getRunRef(), "exam=" + exam.getCode() + " allocated=" + allocated
                + " pending=" + (now.results().size() - allocated));
        return view(r, true);
    }

    @Transactional
    public void discard(String runRef) {
        AllocationRun r = runs.findByRunRef(runRef).orElseThrow(() -> ApiException.notFound("Allocation run"));
        if (!"PREVIEW".equals(r.getStatus())) throw ApiException.conflict("RUN_NOT_DISCARDABLE", "Only a preview can be discarded");
        r.setStatus("DISCARDED");
        audit.record("ALLOCATION_PREVIEW_DISCARDED", "ALLOCATION_RUN", runRef, null);
    }

    @Transactional(readOnly = true)
    public List<RunView> runs(Long examId) {
        return runs.findByExamIdOrderByIdDesc(examId).stream().map(r -> view(r, false)).toList();
    }

    @Transactional(readOnly = true)
    public RunView run(String runRef) {
        return view(runs.findByRunRef(runRef).orElseThrow(() -> ApiException.notFound("Allocation run")), true);
    }

    // ------------------------------------------------------------------ manual changes

    /** Assigns a candidate who has no allocation (e.g. from the pending queue) to a centre chosen by the administrator. */
    @Transactional
    public AllocationQueries.AllocationRow assign(ManualRequest req) {
        requireReason(req.reason());
        ExamApplication app = applications.findById(req.applicationId()).orElseThrow(() -> ApiException.notFound("Application"));
        examLock.lock(app.getExamId());
        if (app.getStatus() != ApplicationStatus.SUBMITTED) {
            throw ApiException.unprocessable("NOT_SUBMITTED", "Only submitted applications can be allocated");
        }
        if (allocations.findByActiveKey(String.valueOf(app.getId())).isPresent()) {
            throw ApiException.conflict("ALREADY_ALLOCATED", "This candidate already has a centre; use reassign instead");
        }
        Examination exam = exams.requireExam(app.getExamId());
        Seat seat = freeSeat(exam, req.centreId(), req.shiftId());
        CentreAllocation a = create(app.getId(), exam, seat.centreId(), seat.labId(), seat.shiftId(), seat.seatNo(),
                rankOf(app, seat.city()), "MANUAL", req.reason(), null);
        AdmitCard card = admitCards.issue(a);
        notifyAllocated(a, card, exam);
        audit.record("ALLOCATION_MANUAL", "CENTRE_ALLOCATION", a.getAllocationRef(), "application=" + app.getApplicationNumber()
                + " reason=" + req.reason());
        return AllocationQueries.row(a);
    }

    /** Moves an allocated candidate to another centre and/or shift; the old admit card is replaced. */
    @Transactional
    public AllocationQueries.AllocationRow reassign(Long allocationId, ReassignRequest req) {
        requireReason(req.reason());
        CentreAllocation old = allocations.findById(allocationId).orElseThrow(() -> ApiException.notFound("Allocation"));
        examLock.lock(old.getExamId());
        old = allocations.findById(allocationId).orElseThrow();
        em.refresh(old);
        if (!ACTIVE.equals(old.getStatus())) throw ApiException.conflict("ALLOCATION_NOT_ACTIVE", "This allocation is no longer active");
        Examination exam = exams.requireExam(old.getExamId());
        end(old, "REPLACED", req.reason());
        admitCards.retire(old.getApplicationId(), "REPLACED", "Reassigned: " + req.reason());
        Seat seat = freeSeat(exam, req.centreId(), req.shiftId());
        ExamApplication app = applications.findById(old.getApplicationId()).orElseThrow();
        CentreAllocation a = create(app.getId(), exam, seat.centreId(), seat.labId(), seat.shiftId(), seat.seatNo(),
                rankOf(app, seat.city()), "MANUAL", req.reason(), null);
        AdmitCard card = admitCards.issue(a);
        ExamCentre c = centres.findById(a.getCentreId()).orElseThrow();
        CandidateProfile cand = candidates.findById(a.getCandidateId()).orElseThrow();
        notifications.notify(cand.getId(), "EMAIL", "ALLOCATION_CHANGED", cand.getEmail(), Map.of("name", cand.getFullName(),
                "examName", exam.getName(), "detail", "new centre " + c.getName() + ", " + c.getCity() + " (admit card " + card.getCardNo() + ")"));
        audit.record("ALLOCATION_REASSIGNED", "CENTRE_ALLOCATION", a.getAllocationRef(), "from=" + old.getAllocationRef()
                + " reason=" + req.reason());
        return AllocationQueries.row(a);
    }

    /** Cancels an allocation; the admit card is revoked and the candidate goes back to the pending queue. */
    @Transactional
    public void cancel(Long allocationId, String reason) {
        requireReason(reason);
        CentreAllocation a = allocations.findById(allocationId).orElseThrow(() -> ApiException.notFound("Allocation"));
        examLock.lock(a.getExamId());
        em.refresh(a);
        if (!ACTIVE.equals(a.getStatus())) throw ApiException.conflict("ALLOCATION_NOT_ACTIVE", "This allocation is no longer active");
        end(a, "CANCELLED", reason);
        admitCards.retire(a.getApplicationId(), "REVOKED", "Allocation cancelled: " + reason);
        openPending(a.getApplicationId(), a.getExamId(), "ALLOCATION_CANCELLED", "Allocation cancelled: " + reason, null);
        CandidateProfile cand = candidates.findById(a.getCandidateId()).orElseThrow();
        notifications.notify(cand.getId(), "EMAIL", "ALLOCATION_CHANGED", cand.getEmail(), Map.of("name", cand.getFullName(),
                "examName", exams.requireExam(a.getExamId()).getName(), "detail", "your allocation was cancelled; a new centre will be allotted"));
        audit.record("ALLOCATION_CANCELLED", "CENTRE_ALLOCATION", a.getAllocationRef(), "reason=" + reason);
    }

    // ------------------------------------------------------------------ internals

    private record Computation(List<AllocationEngine.Result> results, int excluded, String hash) {}

    private record Seat(Long centreId, String city, Long labId, Long shiftId, int seatNo) {}

    /** Runs the engine for every submitted application of the exam that has no active allocation. */
    private Computation compute(Examination exam, boolean useFallback) {
        Map<Long, String> cityNames = exam.getCities().stream().collect(Collectors.toMap(ExamCity::getId, ExamCity::getCityName));
        Set<Long> allocated = allocations.findByExamIdAndStatus(exam.getId(), ACTIVE).stream()
                .map(CentreAllocation::getApplicationId).collect(Collectors.toSet());
        List<AllocationEngine.Candidate> input = new ArrayList<>();
        int excluded = 0;
        for (ExamApplication a : applications.findByExamIdOrderByIdAsc(exam.getId())) {
            if (a.getStatus() != ApplicationStatus.SUBMITTED) {
                if (a.getStatus() != ApplicationStatus.CANCELLED) excluded++;
                continue;
            }
            if (allocated.contains(a.getId())) continue;
            List<String> prefs = a.getCityPreferences().stream().sorted(Comparator.comparingInt(CityPreference::getPriority))
                    .map(p -> cityNames.get(p.getExamCityId())).filter(Objects::nonNull).toList();
            input.add(new AllocationEngine.Candidate(a.getId(), a.getSubmittedAt(), prefs));
        }
        List<ExamShift> shifts = activeShifts(exam);
        List<AllocationEngine.Centre> engineCentres = activeCentres();
        Set<String> taken = takenSeats(exam, shifts);
        List<AllocationEngine.Result> results = AllocationEngine.allocate(input,
                shifts.stream().map(s -> new AllocationEngine.Shift(s.getId(), s.getStartsAt())).toList(), engineCentres, taken, useFallback);
        String hash = Hashing.sha256Hex(results.stream().map(r -> r.applicationId() + "|" + r.outcome() + "|" + r.centreId() + "|"
                + r.labId() + "|" + r.shiftId() + "|" + r.seatNo() + "|" + r.reasonCode()).collect(Collectors.joining("\n")));
        return new Computation(results, excluded, hash);
    }

    private List<ExamShift> activeShifts(Examination exam) {
        return exam.getShifts().stream().filter(ExamShift::isActive).filter(s -> s.getStartsAt() != null).toList();
    }

    private List<AllocationEngine.Centre> activeCentres() {
        List<ExamCentre> active = centres.findByStatus(CentreService.ACTIVE);
        Map<Long, List<CentreLab>> byCentre = labs.findByCentreIdIn(active.stream().map(ExamCentre::getId).toList()).stream()
                .filter(CentreLab::isActive).collect(Collectors.groupingBy(CentreLab::getCentreId));
        return active.stream().filter(c -> byCentre.containsKey(c.getId()))
                .map(c -> new AllocationEngine.Centre(c.getId(), c.getCentreCode(), c.getCity(),
                        byCentre.get(c.getId()).stream().map(l -> new AllocationEngine.Lab(l.getId(), l.getLabCode(), l.getSeats())).toList()))
                .toList();
    }

    /**
     * Seats already used, keyed lab:shift:seat for this exam's shifts. Includes this exam's active allocations and the
     * active allocations of other examinations whose shift overlaps in time (same physical seat).
     */
    private Set<String> takenSeats(Examination exam, List<ExamShift> shifts) {
        Set<String> taken = new HashSet<>();
        List<CentreAllocation> all = em.createQuery("select a from CentreAllocation a where a.status = 'ACTIVE'", CentreAllocation.class)
                .getResultList();
        if (all.isEmpty()) return taken;
        Map<Long, ExamShift> shiftById = new HashMap<>();
        em.createQuery("select s from ExamShift s", ExamShift.class).getResultList().forEach(s -> shiftById.put(s.getId(), s));
        for (CentreAllocation a : all) {
            ExamShift other = shiftById.get(a.getShiftId());
            for (ExamShift s : shifts) {
                if (a.getShiftId().equals(s.getId()) || (other != null && overlaps(other, s))) {
                    taken.add(AllocationEngine.seatKey(a.getLabId(), s.getId(), a.getSeatNo()));
                }
            }
        }
        return taken;
    }

    static boolean overlaps(ExamShift a, ExamShift b) {
        if (a.getStartsAt() == null || b.getStartsAt() == null) return false;
        Instant aEnd = a.getStartsAt().plusSeconds(a.getDurationMinutes() * 60L), bEnd = b.getStartsAt().plusSeconds(b.getDurationMinutes() * 60L);
        return a.getStartsAt().isBefore(bEnd) && b.getStartsAt().isBefore(aEnd);
    }

    /** First free seat at the chosen centre (optionally a specific shift): earliest shift, lab code order, lowest seat. */
    private Seat freeSeat(Examination exam, Long centreId, Long shiftId) {
        ExamCentre c = centres.findById(centreId).orElseThrow(() -> ApiException.notFound("Centre"));
        if (!CentreService.ACTIVE.equals(c.getStatus())) throw ApiException.unprocessable("CENTRE_NOT_ACTIVE", "The centre is " + c.getStatus());
        List<ExamShift> shifts = activeShifts(exam).stream().filter(s -> shiftId == null || s.getId().equals(shiftId))
                .sorted(Comparator.comparing(ExamShift::getStartsAt)).toList();
        if (shifts.isEmpty()) throw ApiException.unprocessable("NO_SHIFT", "No active shift matches");
        Set<String> taken = takenSeats(exam, activeShifts(exam));
        List<CentreLab> ls = labs.findByCentreIdOrderByLabCodeAsc(centreId).stream().filter(CentreLab::isActive).toList();
        for (ExamShift s : shifts) {
            for (CentreLab l : ls) {
                for (int seat = 1; seat <= l.getSeats(); seat++) {
                    if (!taken.contains(AllocationEngine.seatKey(l.getId(), s.getId(), seat))) {
                        return new Seat(c.getId(), c.getCity(), l.getId(), s.getId(), seat);
                    }
                }
            }
        }
        throw ApiException.conflict("CENTRE_FULL", "No free seat at " + c.getName() + (shiftId == null ? "" : " in this shift"));
    }

    private CentreAllocation create(Long applicationId, Examination exam, Long centreId, Long labId, Long shiftId, int seatNo,
                                    Integer rank, String method, String reason, Long runId) {
        ExamApplication app = applications.findById(applicationId).orElseThrow();
        CentreAllocation a = new CentreAllocation();
        a.setAllocationRef(Refs.prefixed("ALC", 10));
        a.setApplicationId(applicationId);
        a.setCandidateId(app.getCandidateId());
        a.setExamId(exam.getId());
        a.setCentreId(centreId);
        a.setLabId(labId);
        a.setShiftId(shiftId);
        a.setSeatNo(seatNo);
        a.setPreferenceRank(rank);
        a.setMethod(method);
        a.setStatus(ACTIVE);
        a.setActiveKey(String.valueOf(applicationId));
        a.setSeatKey(AllocationEngine.seatKey(labId, shiftId, seatNo));
        a.setRunId(runId);
        a.setReason(reason);
        a.setCreatedBy(actor());
        a.setCreatedAt(Instant.now());
        a = allocations.saveAndFlush(a);       // unique keys reject a double booking here
        pending.findByOpenKey(String.valueOf(applicationId)).ifPresent(p -> {
            p.setStatus("RESOLVED");
            p.setOpenKey(null);
            p.setResolvedAt(Instant.now());
        });
        return a;
    }

    private void end(CentreAllocation a, String status, String reason) {
        a.setStatus(status);
        a.setActiveKey(null);
        a.setSeatKey(null);
        a.setEndedAt(Instant.now());
        a.setEndReason(reason);
        allocations.saveAndFlush(a);
    }

    private void openPending(Long applicationId, Long examId, String code, String reason, Long runId) {
        PendingAllocation p = pending.findByOpenKey(String.valueOf(applicationId)).orElseGet(PendingAllocation::new);
        if (p.getId() == null) {
            p.setApplicationId(applicationId);
            p.setExamId(examId);
            p.setStatus("OPEN");
            p.setOpenKey(String.valueOf(applicationId));
            p.setCreatedAt(Instant.now());
        }
        p.setReasonCode(code);
        p.setReason(reason);
        p.setRunId(runId);
        pending.save(p);
    }

    private Integer rankOf(ExamApplication app, String city) {
        Map<Long, String> names = exams.requireExam(app.getExamId()).getCities().stream()
                .collect(Collectors.toMap(ExamCity::getId, ExamCity::getCityName));
        return app.getCityPreferences().stream().filter(p -> city.equalsIgnoreCase(names.get(p.getExamCityId())))
                .map(CityPreference::getPriority).findFirst().orElse(null);
    }

    private void notifyAllocated(CentreAllocation a, AdmitCard card, Examination exam) {
        AdmitCardService.CardDetails d = admitCards.details(card);
        CandidateProfile cand = candidates.findById(a.getCandidateId()).orElseThrow();
        Map<String, String> vars = Map.of("name", cand.getFullName(), "examName", exam.getName(), "centreName", d.centreName(),
                "address", d.address(), "city", d.city(), "shift", d.shiftCode(), "date", AdmitCardService.WHEN.format(d.startsAt()),
                "seat", d.seat(), "reporting", AdmitCardService.WHEN.format(d.reportingAt()), "cardNo", card.getCardNo());
        notifications.notify(cand.getId(), "EMAIL", "CENTRE_ALLOCATED", cand.getEmail(), vars);
        notifications.notify(cand.getId(), "SMS", "CENTRE_ALLOCATED", cand.getMobile(), vars);
    }

    private Map<String, Object> summary(List<AllocationEngine.Result> results, int excluded) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("candidates", results.size());
        s.put("allocated", results.stream().filter(r -> AllocationEngine.ALLOCATED.equals(r.outcome())).count());
        s.put("fallback", results.stream().filter(r -> AllocationEngine.FALLBACK.equals(r.outcome())).count());
        s.put("pending", results.stream().filter(r -> AllocationEngine.PENDING.equals(r.outcome())).count());
        s.put("firstPreference", results.stream().filter(r -> Integer.valueOf(1).equals(r.preferenceRank())).count());
        s.put("notEligible", excluded);
        return s;
    }

    @SuppressWarnings("unchecked")
    private RunView view(AllocationRun r, boolean withLines) {
        Map<String, Object> summary;
        try {
            summary = json.readValue(r.getSummaryJson(), Map.class);
        } catch (Exception e) {
            summary = Map.of();
        }
        List<RunLineView> lines = List.of();
        if (withLines) {
            List<AllocationRunLine> ls = runLines.findByRunIdOrderByIdAsc(r.getId());
            Map<Long, ExamApplication> apps = applications.findAllById(ls.stream().map(AllocationRunLine::getApplicationId).toList())
                    .stream().collect(Collectors.toMap(ExamApplication::getId, a -> a));
            Map<Long, CandidateProfile> cands = candidates.findAllById(apps.values().stream().map(ExamApplication::getCandidateId).toList())
                    .stream().collect(Collectors.toMap(CandidateProfile::getId, c -> c));
            Map<Long, ExamCentre> cs = centres.findAll().stream().collect(Collectors.toMap(ExamCentre::getId, c -> c));
            Map<Long, CentreLab> lbs = labs.findAll().stream().collect(Collectors.toMap(CentreLab::getId, l -> l));
            Map<Long, String> shiftCodes = exams.requireExam(r.getExamId()).getShifts().stream()
                    .collect(Collectors.toMap(ExamShift::getId, ExamShift::getCode));
            lines = ls.stream().map(l -> {
                ExamApplication app = apps.get(l.getApplicationId());
                CandidateProfile cand = app == null ? null : cands.get(app.getCandidateId());
                ExamCentre c = l.getCentreId() == null ? null : cs.get(l.getCentreId());
                CentreLab lab = l.getLabId() == null ? null : lbs.get(l.getLabId());
                return new RunLineView(l.getApplicationId(), app == null ? null : app.getApplicationNumber(),
                        cand == null ? null : cand.getFullName(), l.getOutcome(), l.getPreferenceRank(), l.getCity(),
                        c == null ? null : c.getCentreCode(), c == null ? null : c.getName(), lab == null ? null : lab.getLabCode(),
                        l.getShiftId() == null ? null : shiftCodes.get(l.getShiftId()), l.getSeatNo(), l.getDistanceKm(), l.getReason());
            }).toList();
        }
        return new RunView(r.getId(), r.getRunRef(), r.getExamId(), r.getStatus(), r.isUseFallback(), summary, r.getCreatedBy(),
                r.getCreatedAt(), r.getConfirmedBy(), r.getConfirmedAt(), lines);
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
    }

    private static String actor() {
        return CurrentPrincipal.optional().map(p -> p.displayName()).orElse("SYSTEM");
    }
}
