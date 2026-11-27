package org.noep.sa2.vault.security;

import java.util.List;

/**
 * Port to the hardware security module / key management service. Master keys never leave the provider;
 * SA2 asks it to generate, wrap and unwrap data keys (envelope encryption). The local {@link MockKmsAdapter}
 * implements it for development; a real HSM/KMS adapter replaces it without changes to the vault workflow.
 */
public interface KeyManagementService {

    /** A fresh 256-bit data key: plaintext (use, then wipe) and its wrapped form (store). */
    record DataKey(byte[] plaintext, byte[] wrapped, String alias, int keyVersion) {}

    record Wrapped(byte[] wrapped, String alias, int keyVersion) {}

    record MasterKeyStatus(String alias, int keyVersion, String status, java.time.Instant createdAt) {}

    DataKey generateDataKey(String alias, String context);

    Wrapped wrap(String alias, byte[] plaintext, String context);

    /** @throws IntegrityException when the wrapped key or its context does not authenticate */
    byte[] unwrap(String alias, int keyVersion, byte[] wrapped, String context);

    /** Creates a new master key version; older versions stay usable for unwrapping only. */
    int rotate(String alias);

    int currentVersion(String alias);

    List<MasterKeyStatus> status();

    String providerName();
}
