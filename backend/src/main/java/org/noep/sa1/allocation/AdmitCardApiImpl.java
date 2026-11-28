package org.noep.sa1.allocation;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.noep.sa1.application.ExamApplicationRepository;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.centre.CentreLabRepository;
import org.noep.sa1.centre.ExamCentre;
import org.noep.sa1.centre.ExamCentreRepository;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExamShift;
import org.noep.sa1.examconfig.Examination;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdmitCardApiImpl implements AdmitCardApi {

    private final AdmitCardService admitCards;
    private final AdmitCardRepository cards;
    private final CentreAllocationRepository allocations;
    private final ExamCentreRepository centres;
    private final CentreLabRepository labs;
    private final CandidateRepository candidates;
    private final ExamApplicationRepository applications;
    private final ExamConfigService exams;

    @Override
    public Optional<SeatAllocation> byQrToken(String tokenOrUrl) {
        if (tokenOrUrl == null) return Optional.empty();
        String t = tokenOrUrl.trim();
        int i = t.indexOf("token=");
        if (i >= 0) t = t.substring(i + 6);
        return admitCards.cardForToken(t).map(this::fromCard);
    }

    @Override
    public Optional<SeatAllocation> byAdmitCardNo(String cardNo) {
        return cardNo == null ? Optional.empty() : cards.findByCardNo(cardNo.trim().toUpperCase()).map(this::fromCard);
    }

    @Override
    public List<SeatAllocation> roster(String centreCode, String examCode) {
        ExamCentre c = centres.findByCentreCode(centreCode).orElse(null);
        if (c == null) return List.of();
        return allocations.findByCentreIdAndStatus(c.getId(), "ACTIVE").stream()
                .map(this::fromAllocation)
                .filter(s -> examCode == null || examCode.equals(s.examCode()))
                .sorted(Comparator.comparing(SeatAllocation::shiftStartsAt).thenComparing(SeatAllocation::seatLabel)).toList();
    }

    @Override
    public List<SeatAllocation> forCandidate(Long candidateId) {
        return allocations.findAll().stream().filter(a -> candidateId.equals(a.getCandidateId()) && "ACTIVE".equals(a.getStatus()))
                .map(this::fromAllocation).toList();
    }

    @Override
    public List<Centre> centres() {
        return centres.findAllByOrderByCityAscCentreCodeAsc().stream()
                .map(c -> new Centre(c.getCentreCode(), c.getName(), c.getCity(), c.getStatus())).toList();
    }

    private SeatAllocation fromCard(AdmitCard card) {
        CentreAllocation a = allocations.findById(card.getAllocationId()).orElseThrow();
        SeatAllocation s = fromAllocation(a);
        boolean valid = "VALID".equals(card.getStatus()) && "ACTIVE".equals(a.getStatus());
        return new SeatAllocation(s.allocationRef(), card.getCardNo(), valid, s.applicationNumber(), s.candidateId(), s.neid(),
                s.candidateName(), s.examCode(), s.examName(), s.centreCode(), s.centreName(), s.centreCity(), s.labCode(), s.seatLabel(),
                s.shiftCode(), s.shiftStartsAt(), s.durationMinutes());
    }

    private SeatAllocation fromAllocation(CentreAllocation a) {
        ExamCentre c = centres.findById(a.getCentreId()).orElseThrow();
        var lab = labs.findById(a.getLabId()).orElseThrow();
        var cand = candidates.findById(a.getCandidateId()).orElseThrow();
        var app = applications.findById(a.getApplicationId()).orElseThrow();
        Examination e = exams.requireExam(a.getExamId());
        ExamShift sh = e.getShifts().stream().filter(x -> x.getId().equals(a.getShiftId())).findFirst().orElseThrow();
        String cardNo = cards.findByActiveKey(String.valueOf(a.getApplicationId())).map(AdmitCard::getCardNo).orElse(null);
        return new SeatAllocation(a.getAllocationRef(), cardNo, cardNo != null && "ACTIVE".equals(a.getStatus()), app.getApplicationNumber(),
                cand.getId(), cand.getNeid(), cand.getFullName(), e.getCode(), e.getName(), c.getCentreCode(), c.getName(), c.getCity(),
                lab.getLabCode(), AdmitCardService.seatLabel(lab.getLabCode(), a.getSeatNo()), sh.getCode(), sh.getStartsAt(), sh.getDurationMinutes());
    }
}
