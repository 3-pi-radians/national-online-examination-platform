package org.noep.common.util;

public final class Masking {
    private Masking() {}

    public static String mobile(String mobile) {
        if (mobile == null || mobile.length() < 4) {
            return "******";
        }
        return "******" + mobile.substring(mobile.length() - 4);
    }

    public static String email(String email) {
        if (email == null || !email.contains("@")) {
            return "***";
        }
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String visible = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return visible + "***" + email.substring(at);
    }
}
