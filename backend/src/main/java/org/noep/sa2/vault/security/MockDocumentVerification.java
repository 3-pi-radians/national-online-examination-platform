package org.noep.sa2.vault.security;

import org.noep.common.util.Refs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Simulated verifier: documents whose file name contains "unverifiable" fail, everything else verifies. */
@Component
@ConditionalOnProperty(name = "noep.vault.mock-adapters", havingValue = "true", matchIfMissing = true)
public class MockDocumentVerification implements DocumentVerificationService {
    @Override
    public Result verify(String docType, String fileName, String sha256) {
        boolean fail = fileName.toLowerCase(Locale.ROOT).contains("unverifiable");
        return new Result(fail ? "UNVERIFIABLE" : "VERIFIED_SIMULATED", Refs.prefixed("DV", 10));
    }
}
