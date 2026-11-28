package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.util.Refs;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.noep.sa1.allocation.api.AdmitCardApi.SeatAllocation;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Gate check-in at the centre: the admit card (QR token or card number) is resolved through SA1's contract,
 * checked against this centre and the reporting window, the candidate's identity is confirmed (mock biometric or
 * a visual photo-ID check), attendance is recorded once, and the exam session is created.
 */
@Service
@RequiredArgsConstructor
public class CheckinService {

    public static final List<String> IDENTITY_METHODS = List.of("BIOMETRIC_MOCK", "PHOTO_ID_VISUAL");

    private final AdmitCardApi sa1;
    private final CheckinRepository checkins;
    private final ExamSessionRepository sessions;
    private final DeliveryConfigService rules;
    private final CentreAccess access;
    private final EdgeNodeService nodes;
    private final AuditService audit;

    public record Lookup(SeatAllocation seat, String verdict, String message, boolean late, Long checkinId, Instant checkedInAt) {}

    public record CheckinRequest(String admitCard, String centreCode, String identityMethod, boolean identityConfirmed, String idLast4) {}

    /** Resolves an admit card for the gate screen without recording anything. */
    @Transactional(readOnly = true)
    public Lookup lookup(String admitCard, String centreCode) {
        access.require(centreCode);
        SeatAllocation s = resolve(admitCard);
        Optional<Checkin> done = checkins.findByAllocationRef(s.allocationRef());
        String problem = problem(s, centreCode, Instant.now());
        boolean late = Instant.now().isAfter(s.shiftStartsAt());
        if (done.isPresent()) return new Lookup(s, "ALREADY_CHECKED_IN", "Checked in at " + done.get().getCheckedInAt(), done.get().isLate(),
                done.get().getId(), done.get().getCheckedInAt());
        return new Lookup(s, problem == null ? "OK" : "BLOCKED", problem == null ? (late ? "Late arrival – entry still open" : "Admit card valid") : problem,
                late, null, null);
    }

    @Transactional
    public Map<String, Object> checkIn(CheckinRequest r) {
        access.require(r.centreCode());
        if (!IDENTITY_METHODS.contains(r.identityMethod())) throw ApiException.badRequest("IDENTITY_METHOD", "Choose how identity was verified");
        if (!r.identityConfirmed()) throw ApiException.unprocessable("IDENTITY_NOT_CONFIRMED", "Confirm that the candidate matches the admit card");
        if ("PHOTO_ID_VISUAL".equals(r.identityMethod()) && (r.idLast4() == null || !r.idLast4().matches("[0-9A-Z]{4}"))) {
            throw ApiException.badRequest("ID_REFERENCE_REQUIRED", "Enter the last four characters of the photo identity document");
        }
        SeatAllocation s = resolve(r.admitCard());
        Instant now = Instant.now();
        if (checkins.findByAllocationRef(s.allocationRef()).isPresent()) {
            throw ApiException.conflict("ALREADY_CHECKED_IN", s.candidateName() + " has already checked in");
        }
        String problem = problem(s, r.centreCode(), now);
        if (problem != null) throw new ApiException(HttpStatus.CONFLICT, code(s, r.centreCode(), now), problem);
        String identityRef = "BIOMETRIC_MOCK".equals(r.identityMethod())
                ? "BIO-" + Refs.prefixed("M", 8) + " (simulated match)" : "Photo ID ending " + r.idLast4();
        Checkin c = new Checkin();
        c.setAllocationRef(s.allocationRef());
        c.setAdmitCardNo(s.admitCardNo());
        c.setApplicationNo(s.applicationNumber());
        c.setCandidateId(s.candidateId());
        c.setNeid(s.neid());
        c.setCandidateName(s.candidateName());
        c.setExamCode(s.examCode());
        c.setExamName(s.examName());
        c.setCentreCode(s.centreCode());
        c.setCentreCity(s.centreCity());
        c.setLabCode(s.labCode());
        c.setSeatLabel(s.seatLabel());
        c.setShiftCode(s.shiftCode());
        c.setShiftStartsAt(s.shiftStartsAt());
        c.setDurationMinutes(s.durationMinutes());
        c.setIdentityMethod(r.identityMethod());
        c.setIdentityRef(identityRef);
        c.setLate(now.isAfter(s.shiftStartsAt()));
        c.setCheckedInBy(CurrentPrincipal.require().displayName());
        c.setCheckedInAt(now);
        try {
            c = checkins.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("ALREADY_CHECKED_IN", s.candidateName() + " has already checked in");
        }
        ExamSession x = new ExamSession();
        x.setSessionRef(Refs.prefixed("SES", 10));
        x.setCheckinId(c.getId());
        x.setCandidateId(s.candidateId());
        x.setExamCode(s.examCode());
        x.setCentreCode(s.centreCode());
        x.setStatus(SessionService.NOT_STARTED);
        x.setStartsAt(s.shiftStartsAt());
        x.setEndsAt(s.shiftStartsAt().plus(Duration.ofMinutes(s.durationMinutes())));
        sessions.save(x);
        nodes.node(s.centreCode(), s.centreCity());
        audit.record("CBT_CHECKED_IN", "CBT_SESSION", x.getSessionRef(), "card=" + s.admitCardNo() + " seat=" + s.seatLabel()
                + " identity=" + r.identityMethod() + (c.isLate() ? " LATE" : ""));
        return Map.of("sessionRef", x.getSessionRef(), "candidateName", s.candidateName(), "seat", s.seatLabel(), "late", c.isLate(),
                "checkedInAt", now);
    }

    private SeatAllocation resolve(String admitCard) {
        if (admitCard == null || admitCard.isBlank()) throw ApiException.badRequest("ADMIT_CARD_REQUIRED", "Scan the QR code or enter the admit card number");
        String in = admitCard.trim();
        Optional<SeatAllocation> s = in.toUpperCase().startsWith("ADM-") ? sa1.byAdmitCardNo(in) : sa1.byQrToken(in);
        if (s.isEmpty()) {
            audit.record("CBT_ADMIT_CARD_REJECTED", "ADMIT_CARD", null, "input not recognised");
            throw ApiException.unprocessable("ADMIT_CARD_INVALID", "This admit card is not genuine or not recognised");
        }
        if (!s.get().cardValid()) throw ApiException.unprocessable("ADMIT_CARD_NOT_VALID", "This admit card has been replaced or revoked; ask for the latest one");
        return s.get();
    }

    private String problem(SeatAllocation s, String centreCode, Instant now) {
        DeliveryConfigService.Rules rr = rules.rules(s.examCode());
        if (!s.centreCode().equals(centreCode)) return "This candidate is allotted to " + s.centreName() + " (" + s.centreCode() + "), not this centre";
        if (now.isBefore(s.shiftStartsAt().minus(Duration.ofMinutes(rr.reportingOpensMinutes())))) {
            return "Check-in for shift " + s.shiftCode() + " opens " + rr.reportingOpensMinutes() + " minutes before " + s.shiftStartsAt();
        }
        if (now.isAfter(s.shiftStartsAt().plus(Duration.ofMinutes(rr.lateEntryMinutes())))) {
            return "Entry closed " + rr.lateEntryMinutes() + " minutes after the shift started";
        }
        return null;
    }

    private String code(SeatAllocation s, String centreCode, Instant now) {
        if (!s.centreCode().equals(centreCode)) return "WRONG_CENTRE";
        return now.isBefore(s.shiftStartsAt()) ? "CHECKIN_NOT_OPEN" : "LATE_ENTRY_CLOSED";
    }
}
