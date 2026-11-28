package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.noep.sa3.delivery.api.PaperIntakeApi;
import org.springframework.stereotype.Component;

/**
 * Adapter from SA2's distribution port to SA3's published intake contract (sa3.paper-intake.v1). SA2 knows only
 * that contract, never SA3's internals or tables.
 */
@Component
@RequiredArgsConstructor
public class Sa3DeliveryAdapter implements DeliveryPlatformGateway {

    private final PaperIntakeApi sa3;

    @Override
    public DispatchReceipt dispatch(BundleTransfer b) {
        PaperIntakeApi.BundleReceipt r = sa3.receiveBundle(new PaperIntakeApi.Bundle(b.bundleRef(), b.ceremonyRef(), b.examCode(), b.paperRef(),
                b.paperVersion(), b.setLabel(), b.centreCity(), b.shiftCode(), b.shiftStartsAt(), b.releaseNotBefore(), b.iv(), b.ciphertext(),
                b.ciphertextSha256(), b.aad(), b.manifestJson()));
        return new DispatchReceipt(r.bundleRef(), r.received(), r.integrityVerified(), r.receiverRef(), r.receivedAt(), r.detail());
    }

    @Override
    public KeyReleaseReceipt releaseKey(KeyRelease k) {
        PaperIntakeApi.KeyReceipt r = sa3.receiveReleaseKey(new PaperIntakeApi.ReleaseKey(k.ceremonyRef(), k.releaseKey(), k.releaseKeySha256(),
                k.bundleRefs(), k.releasedAt()));
        return new KeyReleaseReceipt(r.ceremonyRef(), r.accepted(),
                r.bundles().stream().map(x -> new BundleVerification(x.bundleRef(), x.decrypted(), x.detail())).toList(), r.receivedAt());
    }
}
