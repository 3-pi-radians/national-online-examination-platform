package org.noep.sa2.vault.security;

/** Raised when authenticated decryption or an integrity check fails. Never carries key or plaintext data. */
public class IntegrityException extends RuntimeException {
    public IntegrityException(String message) {
        super(message);
    }
}
