package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.data.KmsMasterKey;
import org.noep.sa2.vault.data.KmsMasterKeyRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.List;

/**
 * Local stand-in for an HSM/KMS. Master key material is DERIVED inside this adapter
 * (HMAC-SHA256(root secret, alias:version)) and never persisted; only key versions and their status are
 * stored. Wrapping is real AES-256-GCM with the wrap context as associated data. Format: version(4) | iv(12) | ct.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.vault.mock-adapters", havingValue = "true", matchIfMissing = true)
public class MockKmsAdapter implements KeyManagementService {

    private final KmsMasterKeyRepository versions;
    private final VaultProperties props;

    @Override
    @Transactional
    public DataKey generateDataKey(String alias, String context) {
        byte[] dek = AesGcmCipher.newKey();
        Wrapped w = wrap(alias, dek, context);
        return new DataKey(dek, w.wrapped(), alias, w.keyVersion());
    }

    @Override
    @Transactional
    public Wrapped wrap(String alias, byte[] plaintext, String context) {
        int version = currentVersion(alias);
        byte[] master = master(alias, version);
        try {
            AesGcmCipher.Sealed s = AesGcmCipher.encrypt(master, plaintext, "kms|" + alias + "|" + context);
            ByteBuffer out = ByteBuffer.allocate(4 + s.iv().length + s.ciphertext().length);
            out.putInt(version).put(s.iv()).put(s.ciphertext());
            return new Wrapped(out.array(), alias, version);
        } finally {
            AesGcmCipher.wipe(master);
        }
    }

    @Override
    public byte[] unwrap(String alias, int keyVersion, byte[] wrapped, String context) {
        if (wrapped == null || wrapped.length < 4 + 12 + 16) throw new IntegrityException("Malformed wrapped key");
        ByteBuffer in = ByteBuffer.wrap(wrapped);
        int version = in.getInt();
        if (version != keyVersion) throw new IntegrityException("Wrapped key version mismatch");
        byte[] iv = new byte[12];
        in.get(iv);
        byte[] ct = new byte[in.remaining()];
        in.get(ct);
        byte[] master = master(alias, version);
        try {
            return AesGcmCipher.decrypt(master, iv, ct, "kms|" + alias + "|" + context);
        } finally {
            AesGcmCipher.wipe(master);
        }
    }

    @Override
    @Transactional
    public int rotate(String alias) {
        int current = currentVersion(alias);
        versions.findByAliasOrderByKeyVersionDesc(alias).forEach(k -> k.setStatus("DECRYPT_ONLY"));
        KmsMasterKey k = new KmsMasterKey();
        k.setAlias(alias);
        k.setKeyVersion(current + 1);
        k.setStatus("ACTIVE");
        k.setCreatedAt(Instant.now());
        versions.save(k);
        return current + 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public int currentVersion(String alias) {
        List<KmsMasterKey> all = versions.findByAliasOrderByKeyVersionDesc(alias);
        if (!all.isEmpty()) return all.get(0).getKeyVersion();
        KmsMasterKey k = new KmsMasterKey();
        k.setAlias(alias);
        k.setKeyVersion(1);
        k.setStatus("ACTIVE");
        k.setCreatedAt(Instant.now());
        versions.save(k);
        return 1;
    }

    @Override
    public List<MasterKeyStatus> status() {
        return versions.findAllByOrderByAliasAscKeyVersionAsc().stream()
                .map(k -> new MasterKeyStatus(k.getAlias(), k.getKeyVersion(), k.getStatus(), k.getCreatedAt())).toList();
    }

    @Override
    public String providerName() {
        return "Local mock KMS (simulated HSM)";
    }

    private byte[] master(String alias, int version) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(props.kmsRootSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("noep-kms-master|" + alias + "|" + version).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
