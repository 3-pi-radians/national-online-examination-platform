package org.noep.sa3.delivery.cloud;

import lombok.RequiredArgsConstructor;
import org.noep.sa4.evaluation.api.AnswerSheetIntakeApi;
import org.springframework.stereotype.Component;

/**
 * Adapter from SA3's handoff port to SA4's published intake contract (sa4.answer-sheet-intake.v1). The outage switch
 * lets tests and drills simulate SA4 being unreachable; deliveries then stay pending and are retried.
 */
@Component
@RequiredArgsConstructor
public class Sa4EvaluationAdapter implements EvaluationHandoff {

    private final AnswerSheetIntakeApi sa4;
    private volatile boolean outage;

    @Override
    public Receipt deliver(AnswerSnapshot s) {
        if (outage) throw new IllegalStateException("SA4 is unavailable");
        AnswerSheetIntakeApi.Receipt r = sa4.receive(new AnswerSheetIntakeApi.Submission(s.sessionRef(), s.candidateNeid(), s.examCode(),
                s.finalSeq(), s.snapshotJson(), s.sha256()));
        return new Receipt(r.accepted(), r.receiptRef(), r.receivedAt(), r.detail());
    }

    public void simulateOutage(boolean down) {
        this.outage = down;
    }
}
