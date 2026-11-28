package org.noep.sa3.delivery.api;

import java.time.Instant;
import java.util.List;

/**
 * Published SA3 contract "sa3.paper-intake.v1": how the paper vault (SA2) hands encrypted bundles and, at release
 * time, the release key to exam delivery. SA3 verifies every bundle's SHA-256 on receipt and proves the key by
 * decrypting each bundle; plaintext never leaves SA3 except to candidates once the shift has started.
 */
public interface PaperIntakeApi {

    String CONTRACT_VERSION = "sa3.paper-intake.v1";

    record Bundle(String bundleRef, String ceremonyRef, String examCode, String paperRef, int paperVersion, String setLabel,
                  String centreCity, String shiftCode, Instant shiftStartsAt, Instant releaseNotBefore, byte[] iv, byte[] ciphertext,
                  String ciphertextSha256, String aad, String manifestJson) {}

    record BundleReceipt(String bundleRef, boolean received, boolean integrityVerified, String receiverRef, Instant receivedAt,
                         String detail) {}

    record ReleaseKey(String ceremonyRef, byte[] key, String keySha256, List<String> bundleRefs, Instant releasedAt) {}

    record BundleCheck(String bundleRef, boolean decrypted, String detail) {}

    record KeyReceipt(String ceremonyRef, boolean accepted, List<BundleCheck> bundles, Instant receivedAt) {}

    BundleReceipt receiveBundle(Bundle bundle);

    KeyReceipt receiveReleaseKey(ReleaseKey key);
}
