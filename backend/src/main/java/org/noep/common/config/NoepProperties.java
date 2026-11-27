package org.noep.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Strongly typed configuration under the {@code noep.*} prefix (see application.yml). */
@ConfigurationProperties(prefix = "noep")
public record NoepProperties(
        Security security,
        RateLimit rateLimit,
        Registration registration,
        String frontendBaseUrl,
        Seed seed,
        Mock mock) {

    public record Security(String identityPepper, int sessionIdleMinutes, int sessionAbsoluteHours,
                           int loginMaxFailures, int loginLockMinutes) {}

    public record RateLimit(int otpPerMobile, int otpPerIp, int otpWindowMinutes,
                            int loginPerIp, int loginWindowMinutes) {}

    public record Registration(int sessionTtlMinutes) {}

    public record Seed(boolean enabled) {}

    public record Mock(boolean enabled, boolean exposeDevHints, Uidai uidai, DigiLocker digilocker,
                       Payment payment, Notification notification) {
        public record Uidai(String testOtp, int otpTtlSeconds, int maxAttempts) {}
        public record DigiLocker(int clientTimeoutMs, int simulatedTimeoutMs) {}
        public record Payment(String keyId, String webhookSecret, String webhookUrl,
                              boolean webhookAsync, int webhookDelayMs) {}
        public record Notification(double failureRate) {}
    }
}
