package org.noep.sa2;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa2.vault.security.AesGcmCipher;
import org.noep.sa2.vault.security.IntegrityException;
import org.noep.sa2.vault.security.ShamirSecretSharing;
import org.noep.sa2.vault.security.ShamirSecretSharing.Share;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("SA2 – cryptographic building blocks (unit)")
class VaultCryptoTest {

    @Test
    @DisplayName("AES-256-GCM round trip; wrong key, altered ciphertext or altered context are rejected")
    void aesGcm() {
        byte[] key = AesGcmCipher.newKey();
        byte[] plain = "Question paper set A".getBytes(StandardCharsets.UTF_8);
        AesGcmCipher.Sealed s = AesGcmCipher.encrypt(key, plain, "obj-1");
        assertThat(AesGcmCipher.decrypt(key, s.iv(), s.ciphertext(), "obj-1")).isEqualTo(plain);
        assertThat(s.ciphertext()).isNotEqualTo(plain);
        assertThatThrownBy(() -> AesGcmCipher.decrypt(AesGcmCipher.newKey(), s.iv(), s.ciphertext(), "obj-1")).isInstanceOf(IntegrityException.class);
        assertThatThrownBy(() -> AesGcmCipher.decrypt(key, s.iv(), s.ciphertext(), "obj-2")).isInstanceOf(IntegrityException.class);
        byte[] tampered = s.ciphertext().clone();
        tampered[0] ^= 1;
        assertThatThrownBy(() -> AesGcmCipher.decrypt(key, s.iv(), tampered, "obj-1")).isInstanceOf(IntegrityException.class);
        assertThat(AesGcmCipher.encrypt(key, plain, "obj-1").iv()).isNotEqualTo(s.iv()); // fresh IV every time
    }

    @Test
    @DisplayName("Shamir 2-of-3 and 3-of-5: any threshold subset reconstructs the key; fewer shares do not")
    void shamir() {
        byte[] secret = AesGcmCipher.newKey();
        List<Share> shares = ShamirSecretSharing.split(secret, 3, 2);
        assertThat(ShamirSecretSharing.combine(List.of(shares.get(0), shares.get(1)))).isEqualTo(secret);
        assertThat(ShamirSecretSharing.combine(List.of(shares.get(0), shares.get(2)))).isEqualTo(secret);
        assertThat(ShamirSecretSharing.combine(List.of(shares.get(2), shares.get(1)))).isEqualTo(secret);
        List<Share> five = ShamirSecretSharing.split(secret, 5, 3);
        assertThat(ShamirSecretSharing.combine(List.of(five.get(4), five.get(1), five.get(3)))).isEqualTo(secret);
        assertThat(ShamirSecretSharing.combine(List.of(five.get(0), five.get(1)))).isNotEqualTo(secret); // below threshold
        assertThatThrownBy(() -> ShamirSecretSharing.combine(List.of(shares.get(0)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShamirSecretSharing.combine(List.of(shares.get(0), shares.get(0)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShamirSecretSharing.split(secret, 3, 1)).isInstanceOf(IllegalArgumentException.class);
        // a single share reveals nothing directly
        assertThat(shares.get(0).data()).isNotEqualTo(secret);
    }
}
