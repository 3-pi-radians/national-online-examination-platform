package org.noep.sa4.evaluation.api;

import java.time.Instant;

/**
 * Published SA4 contract "sa4.answer-key-intake.v1": the paper vault (SA2) delivers the approved answer key of a
 * paper version (every set, plus the question papers for candidate review) after the examination. Each delivery
 * becomes a new answer-key version in SA4; repeated deliveries of the same export are idempotent.
 */
public interface AnswerKeyIntakeApi {

    String CONTRACT_VERSION = "sa4.answer-key-intake.v1";

    record KeyPackage(String exportRef, String examCode, String paperRef, int paperVersion, int revision, String documentJson, String sha256) {}

    record Receipt(boolean accepted, String receiptRef, Instant receivedAt, String detail) {}

    Receipt receive(KeyPackage keyPackage);
}
