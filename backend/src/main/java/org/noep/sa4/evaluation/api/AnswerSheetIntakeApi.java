package org.noep.sa4.evaluation.api;

import java.time.Instant;

/**
 * Published SA4 contract "sa4.answer-sheet-intake.v1": exam delivery (SA3) hands over each candidate's final answer
 * snapshot. SA4 verifies the SHA-256, stores the sheet once per session and acknowledges with a receipt.
 */
public interface AnswerSheetIntakeApi {

    String CONTRACT_VERSION = "sa4.answer-sheet-intake.v1";

    record Submission(String sessionRef, String candidateNeid, String examCode, long finalSeq, String snapshotJson, String sha256) {}

    record Receipt(boolean accepted, String receiptRef, Instant receivedAt, String detail) {}

    Receipt receive(Submission submission);
}
