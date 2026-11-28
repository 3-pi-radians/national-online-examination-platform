package org.noep.sa3.delivery.cloud;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/** Submissions as the national server holds them, with their SA4 handoff state. */
@Service
@RequiredArgsConstructor
public class NationalReportService {
    private final CloudSubmissionRepository submissions;
    private final CloudAnswerEventRepository events;

    public record SubmissionRow(String sessionRef, String centreCode, String examCode, String neid, long finalSeq, long eventsHeld,
                                String sha256, Instant receivedAt, String sa4Status, String sa4Receipt, Instant sa4DeliveredAt, String sa4Error) {}

    @Transactional(readOnly = true)
    public List<SubmissionRow> submissions() {
        return submissions.findAllByOrderByReceivedAtDesc().stream().limit(300).map(s -> new SubmissionRow(s.getSessionRef(), s.getCentreCode(),
                s.getExamCode(), s.getNeid(), s.getFinalSeq(), events.countBySessionRef(s.getSessionRef()), s.getSha256(), s.getReceivedAt(),
                s.getSa4Status(), s.getSa4Receipt(), s.getSa4DeliveredAt(), s.getSa4Error())).toList();
    }
}
