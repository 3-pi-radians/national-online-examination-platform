package org.noep.sa2.vault.security;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

/**
 * Authenticated encryption with AES-256-GCM (JCA). A fresh 96-bit IV per encryption; the associated data
 * binds each ciphertext to its context (object reference, paper version, set), so a ciphertext copied to a
 * different record fails authentication.
 */
public final class AesGcmCipher {
    public static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private AesGcmCipher() {}

    public record Sealed(byte[] iv, byte[] ciphertext) {}

    public static byte[] newKey() {
        byte[] k = new byte[KEY_BYTES];
        RANDOM.nextBytes(k);
        return k;
    }

    public static Sealed encrypt(byte[] key, byte[] plaintext, String aad) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return new Sealed(iv, c.doFinal(plaintext));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /** @throws IntegrityException when the key is wrong, or the ciphertext, IV or associated data was altered */
    public static byte[] decrypt(byte[] key, byte[] iv, byte[] ciphertext, String aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(ciphertext);
        } catch (AEADBadTagException e) {
            throw new IntegrityException("Authentication tag mismatch: wrong key or tampered ciphertext");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IntegrityException("Decryption failed: " + e.getClass().getSimpleName());
        }
    }

    /** Wipes key material from memory once it is no longer needed. */
    public static void wipe(byte[] secret) {
        if (secret != null) java.util.Arrays.fill(secret, (byte) 0);
    }
}
