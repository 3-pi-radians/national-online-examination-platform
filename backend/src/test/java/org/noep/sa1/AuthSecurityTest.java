package org.noep.sa1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.candidate.NeidGenerator;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Authentication, sessions and authorisation")
class AuthSecurityTest extends ApiTestBase {

    private static final String SEED_PASSWORD = "Demo@12345";
    @Autowired NeidGenerator neidGenerator;
    @Autowired CandidateRepository candidates;

    @Test
    @DisplayName("candidate logs in with NEID or e-mail; wrong password is rejected; logout invalidates the session")
    void loginAndLogout() throws Exception {
        String neid = candidates.findByEmail("ananya.iyer@noep.test").orElseThrow().getNeid();
        String token = login(neid, SEED_PASSWORD);
        assertThat(get("/api/auth/me", token).expect(200).text("displayName")).isEqualTo(neid);
        login("ananya.iyer@noep.test", SEED_PASSWORD);
        assertThat(post("/api/auth/login", null, json("loginId", neid, "password", "Wrong@Pass1")).expect(401).code())
                .isEqualTo("INVALID_CREDENTIALS");
        assertThat(post("/api/auth/login", null, json("loginId", "N00000000000", "password", "x")).expect(401).code())
                .isEqualTo("INVALID_CREDENTIALS");

        post("/api/auth/logout", token, null).expect(204);
        assertThat(get("/api/candidates/me", token).expect(401).code()).isEqualTo("SESSION_INVALID");
        // passwords are stored as BCrypt hashes
        assertThat(jdbc.queryForObject("select password_hash from candidate_auth a join candidate_profile p on a.candidate_id = p.id where p.neid = ?",
                String.class, neid)).startsWith("$2a$12$");
    }

    @Test
    @DisplayName("account is locked after repeated failed logins")
    void lockout() throws Exception {
        String email = "vikram.rao@noep.test";
        for (int i = 0; i < 5; i++) {
            post("/api/auth/login", null, json("loginId", email, "password", "Bad@Password" + i)).expect(401);
        }
        assertThat(post("/api/auth/login", null, json("loginId", email, "password", SEED_PASSWORD)).expect(423).code()).isEqualTo("ACCOUNT_LOCKED");
        jdbc.update("update candidate_auth set locked_until = null where candidate_id = (select id from candidate_profile where email = ?)", email);
        login(email, SEED_PASSWORD);
    }

    @Test
    @DisplayName("expired (idle) and forged sessions are rejected")
    void sessionExpiry() throws Exception {
        String token = login("ananya.iyer@noep.test", SEED_PASSWORD);
        get("/api/candidates/me", token).expect(200);
        jdbc.update("update auth_session set last_seen_at = ? where revoked_at is null", Timestamp.from(Instant.now().minusSeconds(3600)));
        assertThat(get("/api/candidates/me", token).expect(401).code()).isEqualTo("SESSION_EXPIRED");
        assertThat(get("/api/candidates/me", "not-a-real-token").expect(401).code()).isEqualTo("SESSION_INVALID");
    }

    @Test
    @DisplayName("unauthenticated access to protected APIs is refused")
    void unauthenticated() throws Exception {
        assertThat(get("/api/candidates/me", null).expect(401).code()).isEqualTo("UNAUTHENTICATED");
        get("/api/applications", null).expect(401);
        get("/api/admin/applications", null).expect(401);
        post("/api/applications", null, json("examId", 1, "examLanguage", "English", "declaredQualification", "GRADUATION")).expect(401);
        get("/api/exams", null).expect(200); // public catalogue
    }

    @Test
    @DisplayName("candidates cannot use administrative endpoints; admins cannot act as candidates; RBAC is enforced")
    void roleBasedAccess() throws Exception {
        String candidate = login("ananya.iyer@noep.test", SEED_PASSWORD);
        get("/api/admin/applications", candidate).expect(403);
        get("/api/admin/exams", candidate).expect(403);
        post("/api/admin/payments/reconcile", candidate, null).expect(403);

        String admin = adminLogin("admin", "Admin@12345");
        get("/api/candidates/me", admin).expect(403);
        get("/api/admin/exams", admin).expect(200);

        String reviewer = adminLogin("reviewer", "Review@12345");
        get("/api/admin/reviews", reviewer).expect(200);
        get("/api/admin/exams", reviewer).expect(403);
        post("/api/admin/payments/ORD-X/refund", reviewer, json("reason", "test")).expect(403);

        String finance = adminLogin("finance", "Finance@12345");
        get("/api/admin/payments", finance).expect(200);
        get("/api/admin/audit-events", finance).expect(403);
    }

    @Test
    @DisplayName("a candidate cannot see or change another candidate's application or payment")
    void crossCandidateAccess() throws Exception {
        String ananya = login("ananya.iyer@noep.test", SEED_PASSWORD);
        String vikram = login("vikram.rao@noep.test", SEED_PASSWORD);
        long app = createApplication(ananya, "IBPS-PO-27", "GRADUATION");
        get("/api/applications/" + app, ananya).expect(200);
        assertThat(get("/api/applications/" + app, vikram).expect(404).code()).isEqualTo("NOT_FOUND");
        post("/api/applications/" + app + "/eligibility", vikram, null).expect(404);
        post("/api/applications/" + app + "/submit", vikram, null).expect(404);
        assertThat(get("/api/applications", vikram).expect(200).json().findValuesAsText("id")).doesNotContain(String.valueOf(app));
    }

    @Test
    @DisplayName("NEIDs are unique, well-formed and contain no personal data")
    void neidGeneration() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String neid = neidGenerator.next();
            assertThat(NeidGenerator.isWellFormed(neid)).isTrue();
            assertThat(seen.add(neid)).as("duplicate NEID %s", neid).isTrue();
        }
        assertThat(NeidGenerator.isWellFormed("N12345678901")).isFalse();
    }

    @Test
    @DisplayName("the audit trail is hash-chained and tampering is detected")
    void auditChain() throws Exception {
        login("ananya.iyer@noep.test", SEED_PASSWORD);
        String admin = adminLogin("admin", "Admin@12345");
        assertThat(get("/api/admin/audit-events/verify", admin).expect(200).json().get("valid").asBoolean()).isTrue();
        jdbc.update("update audit_event set details = 'tampered' where id = (select min(id) from audit_event where action = 'LOGIN_SUCCESS')");
        var r = get("/api/admin/audit-events/verify", admin).expect(200).json();
        assertThat(r.get("valid").asBoolean()).isFalse();
        assertThat(r.get("firstBrokenId").asLong()).isPositive();
    }
}
