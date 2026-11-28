package org.noep.sa2.vault.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Refs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Local test receiver standing in for SA4. Unwraps the export key with "its" transport key (held by the
 * mock KMS), decrypts and parses the package to prove it is complete, then acknowledges.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.vault.mock-adapters", havingValue = "true", matchIfMissing = true)
public class MockSa4EvaluationPlatform implements EvaluationPlatformGateway {

    private final KeyManagementService kms;
    private final ObjectMapper mapper;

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
            JsonNode doc = mapper.readTree(plain);
            int sets = doc.path("sets").size();
            log.info("Mock SA4 accepted answer-key package {} ({} sets)", pkg.exportRef(), sets);
            return new ExportReceipt(pkg.exportRef(), sets > 0, Refs.prefixed("SA4RCV", 10),
                    "decrypted and parsed " + sets + " set(s) (simulated receiver)", Instant.now());
        } catch (Exception e) {
            return new ExportReceipt(pkg.exportRef(), false, null, "rejected: " + e.getClass().getSimpleName(), Instant.now());
        } finally {
            AesGcmCipher.wipe(key);
            AesGcmCipher.wipe(plain);
        }
    }

    static String sha256(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
