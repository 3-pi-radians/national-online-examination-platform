package org.noep.sa2.vault.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SA2 vault configuration ({@code noep.vault.*}). Secrets come from the environment; the dev defaults are
 * refused in production by {@link VaultSafetyCheck}.
 *
 * @param kmsRootSecret   root secret of the local mock KMS (stands in for HSM-resident master keys)
 * @param sa3AckSecret    shared secret SA3 uses to sign bundle acknowledgements sent to SA2
 * @param mockAdapters    use the local mock KMS / SA3 / SA4 / verification / messaging adapters
 * @param maxUploadBytes  maximum size of an uploaded staff document or question attachment
 */
@ConfigurationProperties(prefix = "noep.vault")
public record VaultProperties(String kmsRootSecret, String sa3AckSecret, boolean mockAdapters, int maxUploadBytes) {
    public VaultProperties {
        if (kmsRootSecret == null || kmsRootSecret.isBlank()) kmsRootSecret = "dev-only-vault-kms-root-change-me";
        if (sa3AckSecret == null || sa3AckSecret.isBlank()) sa3AckSecret = "dev-only-sa3-ack-secret";
        if (maxUploadBytes <= 0) maxUploadBytes = 2 * 1024 * 1024;
    }
}
