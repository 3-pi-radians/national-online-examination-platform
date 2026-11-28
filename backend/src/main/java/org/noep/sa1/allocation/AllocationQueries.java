package org.noep.sa1.allocation;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.application.ExamApplication;
import org.noep.sa1.application.ExamApplicationRepository;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.centre.*;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExamShift;
import org.noep.sa1.examconfig.Examination;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** Read side: allocation lists, utilisation report, pending queue, CSV export and the candidate's own view. */
@Service
@RequiredArgsConstructor
public class AllocationQueries {

    private final CentreAllocationRepository allocations;
    private final PendingAllocationRepository pending;
    private final AdmitCardRepository cards;
    private final ExamCentreRepository centres;
    private final CentreLabRepository labs;
    private final ExamApplicationRepository applications;
    private final CandidateRepository candidates;
    private final ExamConfigService exams;
    private final AdmitCardService admitCards;

    public record AllocationRow(Long id, String allocationRef, Long applicationId, Long examId, Long centreId, Long labId,
                                Long shiftId, int seatNo, Integer preferenceRank, String method, String status,
                                Instant createdAt, String endReason) {}

    /** One allocation with names resolved, for admin tables. */
    public record AllocationLine(Long id, String allocationRef, Long applicationId, String applicationNumber, String candidateName,
                                 String neid, String centreCode, String centreName, String city, String labCode, String seat,
                                 Long shiftId, String shiftCode, Instant startsAt, Integer preferenceRank, String method,
                                 String cardNo, String attention) {}

    public record PendingLine(Long id, Long applicationId, String applicationNumber, String candidateName, String reasonCode,
                              String reason, List<String> preferredCities, Instant createdAt) {}

    public record CentreUsage(Long centreId, String centreCode, String name, String city, String status, int capacityPerShift,
                              int shifts, int allocated, int utilisationPercent) {}

    public record ShiftOption(Long id, String code, String stage, Instant startsAt, int durationMinutes) {}

    public record Overview(Long examId, String examCode, String examName, int submitted, int allocated, int pending,
                           int firstPreference, int fallback, int manual, int needsAttention, List<ShiftOption> shifts,
                           List<CentreUsage> centres, List<AllocationLine> allocations, List<PendingLine> pendingQueue) {}

    public record CandidateAllocation(Long applicationId, String applicationNumber, String examCode, String examName, String status,
                                      String message, AdmitCardService.CardDetails card) {}

    /** Highest seat number currently allotted in a lab (any shift); 0 when the lab is unused. */
    @Transactional(readOnly = true)
    public int highestSeatInUse(Long labId) {
        return allocations.findAll().stream()
                .filter(a -> labId.equals(a.getLabId()) && "ACTIVE".equals(a.getStatus()))
                .mapToInt(CentreAllocation::getSeatNo).max().orElse(0);
    }

    @Transactional(readOnly = true)
    public long activeAtCentre(Long centreId) {
        return allocations.findByCentreIdAndStatus(centreId, "ACTIVE").size();
    }

    @Transactional(readOnly = true)
    public List<AllocationRow> forCentre(Long centreId) {
        return allocations.findByCentreIdOrderByIdDesc(centreId).stream().map(AllocationQueries::row).toList();
    }

    @Transactional(readOnly = true)
    public Overview overview(Long examId) {
        Examination exam = exams.requireExam(examId);
        List<ExamShift> active = exam.getShifts().stream().filter(ExamShift::isActive).toList();
        Map<Long, ExamShift> shifts = exam.getShifts().stream().collect(Collectors.toMap(ExamShift::getId, s -> s));
        Map<Long, ExamCentre> cs = centres.findAll().stream().collect(Collectors.toMap(ExamCentre::getId, c -> c));
        Map<Long, CentreLab> lbs = labs.findAll().stream().collect(Collectors.toMap(CentreLab::getId, l -> l));
        List<CentreAllocation> act = allocations.findByExamIdAndStatus(examId, "ACTIVE");
        List<ExamApplication> apps = applications.findByExamIdOrderByIdAsc(examId);
        Map<Long, ExamApplication> appById = apps.stream().collect(Collectors.toMap(ExamApplication::getId, a -> a));
        Map<Long, CandidateProfile> cands = candidates.findAllById(apps.stream().map(ExamApplication::getCandidateId).toList())
                .stream().collect(Collectors.toMap(CandidateProfile::getId, c -> c));
        Map<String, String> cityNames = exam.getCities().stream().collect(Collectors.toMap(c -> String.valueOf(c.getId()), c -> c.getCityName()));

        List<AllocationLine> lines = act.stream().sorted(Comparator.comparing(CentreAllocation::getId)).map(a -> {
            ExamApplication app = appById.get(a.getApplicationId());
            CandidateProfile cand = cands.get(a.getCandidateId());
            ExamCentre c = cs.get(a.getCentreId());
            CentreLab l = lbs.get(a.getLabId());
            ExamShift s = shifts.get(a.getShiftId());
            String attention = !CentreService.ACTIVE.equals(c.getStatus()) ? "Centre is " + c.getStatus().toLowerCase()
                    : (s == null || !s.isActive()) ? "Shift no longer scheduled"
                    : (!l.isActive() || a.getSeatNo() > l.getSeats()) ? "Lab or seat no longer available" : null;
            String card = cards.findByActiveKey(String.valueOf(a.getApplicationId())).map(AdmitCard::getCardNo).orElse(null);
            return new AllocationLine(a.getId(), a.getAllocationRef(), a.getApplicationId(), app == null ? null : app.getApplicationNumber(),
                    cand == null ? null : cand.getFullName(), cand == null ? null : cand.getNeid(), c.getCentreCode(), c.getName(), c.getCity(),
                    l.getLabCode(), AdmitCardService.seatLabel(l.getLabCode(), a.getSeatNo()), a.getShiftId(), s == null ? null : s.getCode(),
                    s == null ? null : s.getStartsAt(), a.getPreferenceRank(), a.getMethod(), card, attention);
        }).toList();

        List<PendingLine> queue = pending.findByExamIdAndStatusOrderByIdAsc(examId, "OPEN").stream().map(p -> {
            ExamApplication app = appById.get(p.getApplicationId());
            CandidateProfile cand = app == null ? null : cands.get(app.getCandidateId());
            List<String> prefs = app == null ? List.of() : app.getCityPreferences().stream()
                    .map(cp -> cityNames.getOrDefault(String.valueOf(cp.getExamCityId()), "?")).toList();
            return new PendingLine(p.getId(), p.getApplicationId(), app == null ? null : app.getApplicationNumber(),
                    cand == null ? null : cand.getFullName(), p.getReasonCode(), p.getReason(), prefs, p.getCreatedAt());
        }).toList();

        Map<Long, Long> perCentre = act.stream().collect(Collectors.groupingBy(CentreAllocation::getCentreId, Collectors.counting()));
        List<CentreUsage> usage = cs.values().stream()
                .filter(c -> CentreService.ACTIVE.equals(c.getStatus()) || perCentre.containsKey(c.getId()))
                .sorted(Comparator.comparing(ExamCentre::getCity).thenComparing(ExamCentre::getCentreCode))
                .map(c -> {
                    int cap = lbs.values().stream().filter(l -> l.getCentreId().equals(c.getId()) && l.isActive()).mapToInt(CentreLab::getSeats).sum();
                    int used = perCentre.getOrDefault(c.getId(), 0L).intValue();
                    int total = cap * active.size();
                    return new CentreUsage(c.getId(), c.getCentreCode(), c.getName(), c.getCity(), c.getStatus(), cap, active.size(), used,
                            total == 0 ? 0 : (int) Math.round(100.0 * used / total));
                }).toList();

        int submitted = (int) apps.stream().filter(a -> a.getStatus() == org.noep.sa1.application.ApplicationStatus.SUBMITTED).count();
        return new Overview(examId, exam.getCode(), exam.getName(), submitted, act.size(), queue.size(),
                (int) act.stream().filter(a -> Integer.valueOf(1).equals(a.getPreferenceRank())).count(),
                (int) act.stream().filter(a -> "FALLBACK".equals(a.getMethod())).count(),
                (int) act.stream().filter(a -> "MANUAL".equals(a.getMethod())).count(),
                (int) lines.stream().filter(l -> l.attention() != null).count(),
                active.stream().sorted(Comparator.comparing(ExamShift::getSortOrder))
                        .map(s -> new ShiftOption(s.getId(), s.getCode(), s.getStage(), s.getStartsAt(), s.getDurationMinutes())).toList(),
                usage, lines, queue);
    }

    @Transactional(readOnly = true)
    public String csv(Long examId) {
        Overview o = overview(examId);
        StringBuilder sb = new StringBuilder("application_number,candidate,neid,centre_code,centre,city,shift,starts_at,lab,seat,preference,method,admit_card,attention\n");
        for (AllocationLine l : o.allocations()) {
            sb.append(String.join(",", cell(l.applicationNumber()), cell(l.candidateName()), cell(l.neid()), cell(l.centreCode()),
                    cell(l.centreName()), cell(l.city()), cell(l.shiftCode()), cell(l.startsAt()), cell(l.labCode()), cell(l.seat()),
                    cell(l.preferenceRank()), cell(l.method()), cell(l.cardNo()), cell(l.attention()))).append('\n');
        }
        for (PendingLine p : o.pendingQueue()) {
            sb.append(String.join(",", cell(p.applicationNumber()), cell(p.candidateName()), "", "", "", "", "", "", "", "", "",
                    "PENDING", "", cell(p.reason()))).append('\n');
        }
        return sb.toString();
    }

    /** All of the signed-in candidate's submitted applications with their centre status. */
    @Transactional(readOnly = true)
    public List<CandidateAllocation> forCandidate(Long candidateId) {
        List<CandidateAllocation> out = new ArrayList<>();
        for (ExamApplication app : applications.findByCandidateIdOrderByCreatedAtDesc(candidateId)) {
            if (app.getStatus() != org.noep.sa1.application.ApplicationStatus.SUBMITTED) continue;
            Examination exam = exams.requireExam(app.getExamId());
            Optional<AdmitCard> card = cards.findByActiveKey(String.valueOf(app.getId()));
            if (card.isPresent()) {
                out.add(new CandidateAllocation(app.getId(), app.getApplicationNumber(), exam.getCode(), exam.getName(), "ALLOCATED",
                        "Centre allotted – download your admit card", admitCards.details(card.get())));
            } else {
                boolean waiting = pending.findByOpenKey(String.valueOf(app.getId())).isPresent();
                out.add(new CandidateAllocation(app.getId(), app.getApplicationNumber(), exam.getCode(), exam.getName(),
                        waiting ? "PENDING" : "NOT_YET_ALLOCATED",
                        waiting ? "Your centre is being arranged; you will be notified" : "Centres have not been allotted yet", null));
            }
        }
        return out;
    }

    static AllocationRow row(CentreAllocation a) {
        return new AllocationRow(a.getId(), a.getAllocationRef(), a.getApplicationId(), a.getExamId(), a.getCentreId(), a.getLabId(),
                a.getShiftId(), a.getSeatNo(), a.getPreferenceRank(), a.getMethod(), a.getStatus(), a.getCreatedAt(), a.getEndReason());
    }

    private static String cell(Object v) {
        if (v == null) return "";
        String s = String.valueOf(v);
        if (s.matches("^[=+\\-@].*")) s = "'" + s;                 // spreadsheet formula injection
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
