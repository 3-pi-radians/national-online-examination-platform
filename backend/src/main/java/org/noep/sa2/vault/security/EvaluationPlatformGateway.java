package org.noep.sa2.vault.security;

import java.time.Instant;

/**
 * Port: SA2 → SA4 (evaluation and governance) contract "sa2.answer-key-export.v1". The package is sealed with
 * a one-time export key that is wrapped for SA4's transport key in the KMS.
 */
public interface EvaluationPlatformGateway {

    String CONTRACT_VERSION = "sa2.answer-key-export.v1";
    String SA4_TRANSPORT_KEY_ALIAS = "sa4-transport";

    record AnswerKeyPackage(String exportRef, String examCode, String paperRef, int paperVersion, int revisionNo,
                            byte[] iv, byte[] ciphertext, String aad, byte[] wrappedExportKey, int transportKeyVersion,
                            String packageSha256) {}

    record ExportReceipt(String exportRef, boolean accepted, String receiverRef, String detail, Instant receivedAt) {}

    ExportReceipt deliver(AnswerKeyPackage pkg);
}
