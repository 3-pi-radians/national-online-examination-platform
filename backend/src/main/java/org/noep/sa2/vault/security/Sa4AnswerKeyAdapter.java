package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.noep.sa4.evaluation.api.AnswerKeyIntakeApi;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Adapter from SA2's export port to SA4's published intake contract (sa4.answer-key-intake.v1). The sealed package is
 * verified and opened with the SA4 transport key held in the KMS (standing in for SA4's own HSM), and the answer-key
 * document is handed over with its SHA-256; SA2 never touches SA4's storage.
 */
@Component
@RequiredArgsConstructor
public class Sa4AnswerKeyAdapter implements EvaluationPlatformGateway {

    private final KeyManagementService kms;
    private final AnswerKeyIntakeApi sa4;

    @Override
    public ExportReceipt deliver(AnswerKeyPackage pkg) {
        byte[] key = null;
        byte[] plain = null;
        try {
            if (!sha256(pkg.ciphertext()).equals(pkg.packageSha256())) {
                return new ExportReceipt(pkg.exportRef(), false, null, "package hash mismatch", Instant.now());
            }
            key = kms.unwrap(SA4_TRANSPORT_KEY_ALIAS, pkg.transportKeyVersion(), pkg.wrappedExportKey(), pkg.exportRef());
            plain = AesGcmCipher.decrypt(key, pkg.iv(), pkg.ciphertext(), pkg.aad());
            String doc = new String(plain, StandardCharsets.UTF_8);
            AnswerKeyIntakeApi.Receipt r = sa4.receive(new AnswerKeyIntakeApi.KeyPackage(pkg.exportRef(), pkg.examCode(), pkg.paperRef(),
                    pkg.paperVersion(), pkg.revisionNo(), doc, sha256(doc.getBytes(StandardCharsets.UTF_8))));
            return new ExportReceipt(pkg.exportRef(), r.accepted(), r.receiptRef(), r.detail(), r.receivedAt());
        } catch (Exception e) {
            return new ExportReceipt(pkg.exportRef(), false, null, "rejected: " + e.getClass().getSimpleName(), Instant.now());
        } finally {
            AesGcmCipher.wipe(key);
            AesGcmCipher.wipe(plain);
        }
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
