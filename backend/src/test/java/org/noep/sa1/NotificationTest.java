package org.noep.sa1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa1.notification.NotificationService;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Mock SMS / e-mail notifications")
class NotificationTest extends ApiTestBase {

    @Autowired NotificationService notifications;

    @Test
    @DisplayName("registration sends templated notifications; failed deliveries are retried and then given up")
    void deliveryFailureAndRetry() throws Exception {
        String email = "bounce@fail.test";
        String rid = startRegistration("999900000001", uniqueMobile(), email).expect(201).text("registrationId");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200);
        var a = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        var c = consent(a.get("authorizationUrl").asText(), "ALLOW", null);
        post("/api/registration/" + rid + "/digilocker/callback", null, json("state", a.get("state").asText(), "code", c.get("code").asText())).expect(200);
        String neid = post("/api/registration/" + rid + "/complete", null, json("confirmProfile", true, "category", "GEN",
                "pwd", false, "password", PASSWORD, "acceptTerms", true, "notificationConsent", true)).expect(200).text("neid");

        String token = login(neid, PASSWORD);
        var list = get("/api/candidates/me/notifications", token).expect(200).json();
        assertThat(list.findValuesAsText("templateCode")).contains("REGISTRATION_CONFIRMED", "NEID_GENERATED");
        assertThat(list.toString()).contains(neid);
        assertThat(count("select count(*) from notification where template_code = 'NEID_GENERATED' and status = 'SENT'")).isEqualTo(1);
        assertThat(count("select count(*) from notification where template_code = 'REGISTRATION_CONFIRMED' and status = 'FAILED' and attempts = 1")).isEqualTo(1);

        jdbc.update("update notification set next_retry_at = current_timestamp - interval '1' minute where status = 'FAILED'");
        notifications.retryDue();
        jdbc.update("update notification set next_retry_at = current_timestamp - interval '1' minute where status = 'FAILED'");
        notifications.retryDue();
        assertThat(count("select count(*) from notification where template_code = 'REGISTRATION_CONFIRMED' and status = 'GAVE_UP' and attempts = 3")).isEqualTo(1);

        // admin can still trigger a manual retry; the dev outbox shows every simulated message
        String admin = adminLogin("admin", "Admin@12345");
        Long id = jdbc.queryForObject("select id from notification where template_code = 'REGISTRATION_CONFIRMED'", Long.class);
        post("/api/admin/notifications/" + id + "/retry", admin, null).expect(200);
        assertThat(get("/mock-gateway/notifications/outbox", null).expect(200).json().toString()).contains("Your Aadhaar OTP is 123456");
    }
}
