package org.noep.common.util;

import java.security.SecureRandom;
import java.util.Base64;

/** Random, non-guessable references and tokens. */
public final class Refs {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] ALNUM = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private Refs() {}

    public static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** e.g. prefixed("ORD", 12) -> ORD-7KQ2M9XH4TZP */
    public static String prefixed(String prefix, int length) {
        StringBuilder sb = new StringBuilder(prefix).append('-');
        for (int i = 0; i < length; i++) {
            sb.append(ALNUM[RANDOM.nextInt(ALNUM.length)]);
        }
        return sb.toString();
    }

    public static String digits(int length) {
        StringBuilder sb = new StringBuilder();
        sb.append(1 + RANDOM.nextInt(9));
        for (int i = 1; i < length; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    /** Luhn check digit for a numeric string. */
    public static int luhnCheckDigit(String digits) {
        int sum = 0;
        boolean dbl = true;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            dbl = !dbl;
        }
        return (10 - (sum % 10)) % 10;
    }

    public static boolean luhnValid(String digitsWithCheck) {
        String body = digitsWithCheck.substring(0, digitsWithCheck.length() - 1);
        int check = digitsWithCheck.charAt(digitsWithCheck.length() - 1) - '0';
        return luhnCheckDigit(body) == check;
    }
}
