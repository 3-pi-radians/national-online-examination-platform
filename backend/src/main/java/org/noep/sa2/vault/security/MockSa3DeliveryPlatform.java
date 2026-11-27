package org.noep.sa2.vault.security;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Refs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local test receiver standing in for SA3 (exam delivery). Stores received ciphertext in memory, verifies
 * its SHA-256 on receipt, and on key release proves the key by decrypting each bundle (AES-GCM). It never
 * receives plaintext papers.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "noep.vault.mock-adapters", havingValue = "true", matchIfMissing = true)
public class MockSa3DeliveryPlatform implements DeliveryPlatformGateway {

    private final Map<String, BundleTransfer> received = new ConcurrentHashMap<>();

    @Override
    public DispatchReceipt dispatch(BundleTransfer bundle) {
        boolean ok = sha256(bundle.ciphertext()).equals(bundle.ciphertextSha256());
        if (ok) received.put(bundle.bundleRef(), bundle);
        log.info("Mock SA3 received bundle {} integrity={}", bundle.bundleRef(), ok);
        return new DispatchReceipt(bundle.bundleRef(), true, ok, Refs.prefixed("SA3RCV", 10), Instant.now(),
                ok ? "SHA-256 verified by SA3 (simulated receiver)" : "SHA-256 mismatch: bundle rejected");
    }

    @Override
    public KeyReleaseReceipt releaseKey(KeyRelease release) {
        List<BundleVerification> results = new ArrayList<>();
        boolean keyOk = sha256(release.releaseKey()).equals(release.releaseKeySha256());
        for (String ref : release.bundleRefs()) {
            BundleTransfer b = received.get(ref);
            if (b == null) {
                results.add(new BundleVerification(ref, false, "bundle not held by SA3"));
                continue;
            }
            try {
                byte[] plain = AesGcmCipher.decrypt(release.releaseKey(), b.iv(), b.ciphertext(), b.aad());
                results.add(new BundleVerification(ref, true, "decrypted " + plain.length + " bytes"));
                AesGcmCipher.wipe(plain);
            } catch (IntegrityException e) {
                results.add(new BundleVerification(ref, false, e.getMessage()));
            }
        }
        log.info("Mock SA3 received release key for {} ({} bundles)", release.ceremonyRef(), results.size());
        return new KeyReleaseReceipt(release.ceremonyRef(), keyOk && results.stream().allMatch(BundleVerification::decrypted),
                results, Instant.now());
    }

    /** Test hook: forget everything (a fresh SA3). */
    public void reset() {
        received.clear();
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
