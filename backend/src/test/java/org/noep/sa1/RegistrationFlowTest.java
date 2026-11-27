package org.noep.sa1;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa1.candidate.NeidGenerator;
import org.noep.sa4.gateway.mock.server.MockUidaiServer;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Registration: mock Aadhaar OTP + DigiLocker + NEID")
class RegistrationFlowTest extends ApiTestBase {

    @Autowired MockUidaiServer uidai;

    @AfterEach
    void resetClock() {
        uidai.setClock(Clock.systemUTC());
    }

    @Test
    @DisplayName("any other 9999 number resolves to a stable generated sample person who can register and apply")
    void generatedSamplePerson() throws Exception {
        Registered r = register("999912341234", "GEN", false);
        assertThat(r.neid()).startsWith("N");
        JsonNode profile = get("/api/candidates/me", r.token()).expect(200).json();
        assertThat(profile.get("fullName").asText()).isNotBlank();
        long app = createApplication(r.token(), "SSC-CGL-27", "GRADUATION");
        assertThat(app).isPositive();
    }

    @Test
    @DisplayName("successful OTP verification, DigiLocker profile review and profile creation with a permanent NEID")
    void successfulRegistration() throws Exception {
        String mobile = uniqueMobile();
        JsonNode start = startRegistration("999900000001", mobile, "aarav@test.noep").expect(201).json();
        assertThat(start.get("status").asText()).isEqualTo("OTP_SENT");
        assertThat(start.get("devHint").asText()).contains("123456");
        String rid = start.get("registrationId").asText();

        JsonNode verified = post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200).json();
        assertThat(verified.get("status").asText()).isEqualTo("OTP_VERIFIED");
        assertThat(verified.get("maskedIdentityRef").asText()).isEqualTo("XXXX-XXXX-0001");
        assertThat(verified.get("verificationRef").asText()).startsWith("UIDAI-AUTH-");
        assertThat(verified.has("profile")).as("Aadhaar OTP alone must not return personal details").isFalse();

        JsonNode auth = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode decision = consent(auth.get("authorizationUrl").asText(), "ALLOW", null);
        JsonNode review = post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", auth.get("state").asText(), "code", decision.get("code").asText())).expect(200).json();
        assertThat(review.get("status").asText()).isEqualTo("PROFILE_FETCHED");
        assertThat(review.at("/profile/name").asText()).isEqualTo("Aarav Sharma");
        assertThat(review.at("/profile/dateOfBirth").asText()).isEqualTo("2007-05-14");

        JsonNode done = post("/api/registration/" + rid + "/complete", null, json("confirmProfile", true, "category", "GEN",
                "pwd", false, "password", PASSWORD, "acceptTerms", true, "notificationConsent", true)).expect(200).json();
        String neid = done.get("neid").asText();
        assertThat(NeidGenerator.isWellFormed(neid)).isTrue();
        assertThat(neid).doesNotContain("0001").doesNotContain(mobile);

        // completing again is idempotent and returns the same NEID
        assertThat(post("/api/registration/" + rid + "/complete", null, json("confirmProfile", true, "category", "GEN",
                "pwd", false, "password", PASSWORD, "acceptTerms", true, "notificationConsent", true)).expect(200).text("neid"))
                .isEqualTo(neid);

        // nothing sensitive is stored: no identity number anywhere, temporary data cleared
        assertThat(count("select count(*) from candidate_profile where neid = ?", neid)).isEqualTo(1);
        assertThat(count("select count(*) from registration_session where id = ? and provider_uid_token is null and profile_json is null", rid)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select identity_hash from candidate_profile where neid = ?", String.class, neid))
                .doesNotContain("999900000001").hasSize(64);
        assertThat(count("select count(*) from consent_record c join candidate_profile p on c.candidate_id = p.id where p.neid = ?", neid))
                .isGreaterThanOrEqualTo(3);
        assertThat(count("select count(*) from identity_verification v join candidate_profile p on v.candidate_id = p.id where p.neid = ? and v.status = 'SUCCESS'", neid))
                .isEqualTo(1);

        // later logins use the platform password only (no eKYC); the same NEID is returned every time
        int verificationsBefore = count("select count(*) from identity_verification");
        int candidatesBefore = count("select count(*) from candidate_profile");
        String token = login(neid, PASSWORD);
        assertThat(get("/api/candidates/me", token).expect(200).text("neid")).isEqualTo(neid);
        assertThat(get("/api/candidates/me", login("aarav@test.noep", PASSWORD)).expect(200).text("neid")).isEqualTo(neid);
        assertThat(count("select count(*) from identity_verification")).as("no new eKYC on login").isEqualTo(verificationsBefore);
        assertThat(count("select count(*) from candidate_profile")).as("NEID not regenerated on login").isEqualTo(candidatesBefore);
    }

    @Test
    @DisplayName("duplicate registration of the same verified person is blocked")
    void duplicateRegistration() throws Exception {
        register("999900000008", "OBC", false);
        String rid = startRegistration("999900000008", uniqueMobile(), "kavya.again@test.noep").expect(201).text("registrationId");
        var r = post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(409);
        assertThat(r.code()).isEqualTo("DUPLICATE_IDENTITY");
        assertThat(count("select count(*) from audit_event where action = 'DUPLICATE_REGISTRATION_BLOCKED'")).isEqualTo(1);
        // the seeded candidate's mobile/e-mail cannot be reused either
        assertThat(startRegistration("999900000002", "9000000101", "new@test.noep").expect(409).code()).isEqualTo("ALREADY_REGISTERED");
    }

    @Test
    @DisplayName("incorrect OTP is rejected and the attempt recorded")
    void incorrectOtp() throws Exception {
        String rid = startRegistration("999900000002", uniqueMobile(), "p1@test.noep").expect(201).text("registrationId");
        var r = post("/api/registration/" + rid + "/verify-otp", null, json("otp", "000000")).expect(400);
        assertThat(r.code()).isEqualTo("INVALID_OTP");
        assertThat(r.json().at("/details/attemptsRemaining").asInt()).isEqualTo(2);
        assertThat(count("select count(*) from identity_verification where registration_session_id = ? and status = 'FAILED'", rid)).isEqualTo(1);
        // the correct OTP still works within the limit
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200);
    }

    @Test
    @DisplayName("expired OTP is rejected")
    void expiredOtp() throws Exception {
        String rid = startRegistration("999900000003", uniqueMobile(), "p2@test.noep").expect(201).text("registrationId");
        uidai.setClock(Clock.fixed(Instant.now().plus(Duration.ofMinutes(10)), ZoneOffset.UTC));
        var r = post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(410);
        assertThat(r.code()).isEqualTo("OTP_EXPIRED");
        assertThat(post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(409).code()).isEqualTo("REGISTRATION_CLOSED");
    }

    @Test
    @DisplayName("OTP retry limit ends the attempt")
    void otpRetryLimit() throws Exception {
        String rid = startRegistration("999900000004", uniqueMobile(), "p3@test.noep").expect(201).text("registrationId");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", "111111")).expect(400);
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", "222222")).expect(400);
        var r = post("/api/registration/" + rid + "/verify-otp", null, json("otp", "333333")).expect(429);
        assertThat(r.code()).isEqualTo("OTP_ATTEMPTS_EXCEEDED");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(409);
    }

    @Test
    @DisplayName("OTP requests are rate limited per mobile number")
    void otpRateLimit() throws Exception {
        String mobile = uniqueMobile();
        for (int i = 0; i < 3; i++) {
            startRegistration("999900000005", mobile, "rl" + i + "@test.noep").expect(201);
        }
        assertThat(startRegistration("999900000005", mobile, "rl9@test.noep").expect(429).code()).isEqualTo("RATE_LIMITED");
    }

    @Test
    @DisplayName("invalid / unknown identity numbers and UIDAI provider errors are handled safely")
    void identityErrors() throws Exception {
        assertThat(startRegistration("123412341234", uniqueMobile(), "x1@test.noep").expect(400).code()).isEqualTo("INVALID_IDENTITY_NUMBER");
        assertThat(startRegistration("999900005555", uniqueMobile(), "x2@test.noep").expect(422).code()).isEqualTo("IDENTITY_NOT_FOUND");
        var r = startRegistration("999900000099", uniqueMobile(), "x3@test.noep").expect(502);
        assertThat(r.code()).isEqualTo("PROVIDER_ERROR");
        assertThat(r.json().toString()).doesNotContain("K-100").doesNotContain("Exception");
        assertThat(post("/api/registration", null, json("mobile", uniqueMobile(), "email", "x4@test.noep",
                "identityNumber", "999900000001", "consentToVerification", false)).expect(400).code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("DigiLocker: user cancellation, provider failure and timeout are reported and can be retried")
    void digiLockerFailures() throws Exception {
        String rid = startRegistration("999900000006", uniqueMobile(), "sana@test.noep").expect(201).text("registrationId");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200);

        JsonNode a1 = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode denied = consent(a1.get("authorizationUrl").asText(), "DENY", null);
        assertThat(denied.get("error").asText()).isEqualTo("access_denied");
        assertThat(post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", a1.get("state").asText(), "error", "access_denied")).expect(422).code()).isEqualTo("DIGILOCKER_CONSENT_DENIED");
        assertThat(count("select count(*) from consent_record where registration_session_id = ? and consent_type = 'DIGILOCKER_PROFILE' and granted = false", rid)).isEqualTo(1);

        JsonNode a2 = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode c2 = consent(a2.get("authorizationUrl").asText(), "ALLOW", "PROVIDER_ERROR");
        assertThat(post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", a2.get("state").asText(), "code", c2.get("code").asText())).expect(502).code()).isEqualTo("PROVIDER_ERROR");

        JsonNode a3 = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode c3 = consent(a3.get("authorizationUrl").asText(), "ALLOW", "TIMEOUT");
        assertThat(post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", a3.get("state").asText(), "code", c3.get("code").asText())).expect(504).code()).isEqualTo("PROVIDER_TIMEOUT");

        // a forged state is rejected
        JsonNode a4 = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode c4 = consent(a4.get("authorizationUrl").asText(), "ALLOW", null);
        assertThat(post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", "forged-state", "code", c4.get("code").asText())).expect(400).code()).isEqualTo("STATE_MISMATCH");

        // still possible to finish after the failures
        JsonNode a5 = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode c5 = consent(a5.get("authorizationUrl").asText(), "ALLOW", null);
        post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", a5.get("state").asText(), "code", c5.get("code").asText())).expect(200);
    }

    @Test
    @DisplayName("weak passwords are rejected at profile creation")
    void weakPassword() throws Exception {
        String rid = startRegistration("999900000007", uniqueMobile(), "dev@test.noep").expect(201).text("registrationId");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200);
        JsonNode a = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode c = consent(a.get("authorizationUrl").asText(), "ALLOW", null);
        post("/api/registration/" + rid + "/digilocker/callback", null, json("state", a.get("state").asText(), "code", c.get("code").asText())).expect(200);
        assertThat(post("/api/registration/" + rid + "/complete", null, json("confirmProfile", true, "category", "GEN", "pwd", false,
                "password", "password1234", "acceptTerms", true, "notificationConsent", false)).expect(400).code()).isEqualTo("WEAK_PASSWORD");
    }
}
