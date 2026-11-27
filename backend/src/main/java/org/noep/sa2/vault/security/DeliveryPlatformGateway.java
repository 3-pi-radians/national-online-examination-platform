package org.noep.sa2.vault.security;

import java.time.Instant;
import java.util.List;

/**
 * Port: SA2 → SA3 (exam delivery) integration contract "sa2.paper-distribution.v1".
 * Bundles are always encrypted; the release key is sent only after the custodian threshold and the
 * scheduled time are met.
 */
public interface DeliveryPlatformGateway {

    String CONTRACT_VERSION = "sa2.paper-distribution.v1";

    /** An encrypted centre/shift bundle. {@code aad} must be supplied unchanged when decrypting. */
    record BundleTransfer(String bundleRef, String ceremonyRef, String examCode, String paperRef, int paperVersion,
                          String setLabel, String centreCity, String shiftCode, Instant shiftStartsAt,
                          Instant releaseNotBefore, byte[] iv, byte[] ciphertext, String ciphertextSha256, String aad,
                          String manifestJson) {}

    record DispatchReceipt(String bundleRef, boolean received, boolean integrityVerified, String receiverRef,
                           Instant receivedAt, String detail) {}

    record KeyRelease(String ceremonyRef, byte[] releaseKey, String releaseKeySha256, List<String> bundleRefs,
                      Instant releasedAt) {}

    record BundleVerification(String bundleRef, boolean decrypted, String detail) {}

    record KeyReleaseReceipt(String ceremonyRef, boolean accepted, List<BundleVerification> bundles, Instant receivedAt) {}

    DispatchReceipt dispatch(BundleTransfer bundle);

    KeyReleaseReceipt releaseKey(KeyRelease release);
}
