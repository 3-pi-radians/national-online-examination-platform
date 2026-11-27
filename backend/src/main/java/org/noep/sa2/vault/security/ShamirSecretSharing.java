package org.noep.sa2.vault.security;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shamir's (k, n) threshold secret sharing over GF(2^8), byte-wise (polynomial x^8+x^4+x^3+x+1, as in AES).
 * Any k shares reconstruct the secret; k-1 shares reveal nothing about it. Used to split the release key
 * of a key ceremony among key custodians.
 */
public final class ShamirSecretSharing {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x = mulNoTable(x, 3);
        }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }

    private ShamirSecretSharing() {}

    public record Share(int index, byte[] data) {}

    public static List<Share> split(byte[] secret, int n, int k) {
        if (k < 2 || k > n || n > 255) throw new IllegalArgumentException("Require 2 <= k <= n <= 255");
        List<Share> shares = new ArrayList<>();
        for (int i = 1; i <= n; i++) shares.add(new Share(i, new byte[secret.length]));
        int[] coeff = new int[k];
        for (int b = 0; b < secret.length; b++) {
            coeff[0] = secret[b] & 0xff;
            for (int j = 1; j < k; j++) coeff[j] = RANDOM.nextInt(256);
            for (Share s : shares) {
                int y = 0;
                for (int j = k - 1; j >= 0; j--) y = mul(y, s.index()) ^ coeff[j]; // Horner
                s.data()[b] = (byte) y;
            }
        }
        java.util.Arrays.fill(coeff, 0);
        return shares;
    }

    /** Lagrange interpolation at x = 0. The caller must supply at least k distinct shares. */
    public static byte[] combine(List<Share> shares) {
        if (shares.size() < 2) throw new IllegalArgumentException("At least two shares are required");
        Set<Integer> seen = new HashSet<>();
        int len = shares.get(0).data().length;
        for (Share s : shares) {
            if (s.index() < 1 || s.index() > 255 || !seen.add(s.index()) || s.data().length != len) {
                throw new IllegalArgumentException("Invalid or duplicate share");
            }
        }
        byte[] secret = new byte[len];
        for (int b = 0; b < len; b++) {
            int acc = 0;
            for (Share si : shares) {
                int num = 1, den = 1;
                for (Share sj : shares) {
                    if (sj == si) continue;
                    num = mul(num, sj.index());
                    den = mul(den, si.index() ^ sj.index());
                }
                acc ^= mul(si.data()[b] & 0xff, div(num, den));
            }
            secret[b] = (byte) acc;
        }
        return secret;
    }

    private static int mul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }

    private static int div(int a, int b) {
        if (b == 0) throw new ArithmeticException("division by zero in GF(256)");
        if (a == 0) return 0;
        return EXP[(LOG[a] - LOG[b] + 255) % 255];
    }

    private static int mulNoTable(int a, int b) {
        int p = 0;
        while (b != 0) {
            if ((b & 1) != 0) p ^= a;
            a <<= 1;
            if ((a & 0x100) != 0) a ^= 0x11b;
            b >>= 1;
        }
        return p;
    }
}
