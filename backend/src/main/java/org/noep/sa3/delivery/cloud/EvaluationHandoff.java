package org.noep.sa3.delivery.cloud;

import java.time.Instant;

/**
 * Port: SA3 → SA4 (evaluation) contract "sa3.answer-snapshot.v1". The final answer snapshot of a session is
 * handed over once; SA4 checks the SHA-256 and returns a receipt. Evaluation and scoring belong to SA4.
 */
public interface EvaluationHandoff {

    String CONTRACT_VERSION = "sa3.answer-snapshot.v1";

    record AnswerSnapshot(String sessionRef, String candidateNeid, String examCode, long finalSeq, String snapshotJson, String sha256) {}

    record Receipt(boolean accepted, String receiptRef, Instant receivedAt, String detail) {}

    Receipt deliver(AnswerSnapshot snapshot);
}
