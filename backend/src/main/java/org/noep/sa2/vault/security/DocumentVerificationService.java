package org.noep.sa2.vault.security;

/** Port: external verification of staff credentials (university / employer records). */
public interface DocumentVerificationService {
    record Result(String status, String reference) {}

    Result verify(String docType, String fileName, String sha256);
}
