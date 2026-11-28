package org.noep.sa3.delivery.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * AES-256-GCM for the edge server. Storage keys come from a mock TPM/HSM: a root secret from configuration
 * (never in source for production) from which a key per purpose is derived with HMAC-SHA256. A real centre
 * would seal the root in its TPM.
 */
@Component
public class EdgeCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private final String rootSecret;

    public EdgeCrypto(@Value("${noep.cbt.edge-root-secret:dev-only-cbt-edge-root-secret}") String rootSecret) {
        this.rootSecret = rootSecret;
    }

    public boolean usingDevelopmentSecret() {
        return rootSecret.startsWith("dev-only");
    }

    public record Sealed(byte[] iv, byte[] ciphertext) {}

    /** Encrypts a short string for storage; output = base64(iv || ciphertext). */
    public String sealText(String purpose, String plain, String aad) {
        if (plain == null) return null;
        Sealed s = encrypt(key(purpose), plain.getBytes(StandardCharsets.UTF_8), aad);
        byte[] out = new byte[s.iv().length + s.ciphertext().length];
        System.arraycopy(s.iv(), 0, out, 0, s.iv().length);
        System.arraycopy(s.ciphertext(), 0, out, s.iv().length, s.ciphertext().length);
        return Base64.getEncoder().encodeToString(out);
    }

    public String openText(String purpose, String sealed, String aad) {
        if (sealed == null) return null;
        byte[] all = Base64.getDecoder().decode(sealed);
        byte[] plain = decrypt(key(purpose), Arrays.copyOf(all, 12), Arrays.copyOfRange(all, 12, all.length), aad);
        return new String(plain, StandardCharsets.UTF_8);
    }

    /** Wraps a key (e.g. a paper release key) with the mock HSM. */
    public Sealed wrap(byte[] secret, String aad) {
        return encrypt(key("key-wrap"), secret, aad);
    }

    public byte[] unwrap(Sealed s, String aad) {
        return decrypt(key("key-wrap"), s.iv(), s.ciphertext(), aad);
    }

    public static Sealed encrypt(byte[] key, byte[] plain, String aad) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return new Sealed(iv, c.doFinal(plain));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /** @throws SecurityException when the key is wrong or the data or its context was altered */
    public static byte[] decrypt(byte[] key, byte[] iv, byte[] ciphertext, String aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(ciphertext);
        } catch (AEADBadTagException e) {
            throw new SecurityException("Authentication tag mismatch: wrong key or tampered data");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new SecurityException("Decryption failed: " + e.getClass().getSimpleName());
        }
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] key(String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(rootSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("noep-cbt-edge|" + purpose).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
