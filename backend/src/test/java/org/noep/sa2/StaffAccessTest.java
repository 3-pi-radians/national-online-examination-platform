package org.noep.sa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.VaultTestBase;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA2 – staff onboarding, RBAC and separation of duties")
class StaffAccessTest extends VaultTestBase {

    @Test
    @DisplayName("an applicant can log in but holds no permission until approved; approval grants only the assigned subject")
    void applyApproveAndSubjectScope() throws Exception {
        String email = uniqueEmail("setter");
        long id = apply(email, "QUESTION_SETTER", List.of("CS", "PHY"), List.of("English", "Hindi"));
        String applicant = post("/api/staff/auth/login", null, json("email", email, "password", STAFF_PASSWORD)).expect(200).text("token");
        assertThat(get("/api/staff/me", applicant).expect(200).text("status")).isEqualTo("APPLIED");
        // unapproved staff cannot author questions
        createQuestion(applicant, "CS", "Algorithms", version("SINGLE_CORRECT", "EASY", 1, 0, single("Unapproved?", "A"))).expect(403);

        String admin = admin();
        // approval requires a review first
        assertThat(post("/api/admin/staff/" + id + "/approve", admin, json("roles", List.of("QUESTION_SETTER"), "subjects", List.of("CS")))
                .expect(409).code()).isEqualTo("INVALID_TRANSITION");
        post("/api/admin/staff/" + id + "/review", admin, json("remarks", "checking")).expect(200);
        // a setter needs a subject scope
        assertThat(post("/api/admin/staff/" + id + "/approve", admin, json("roles", List.of("QUESTION_SETTER"), "subjects", List.of()))
                .expect(400).code()).isEqualTo("VALIDATION_FAILED");
        JsonNode approved = post("/api/admin/staff/" + id + "/approve", admin, json("roles", List.of("QUESTION_SETTER"),
                "subjects", List.of("CS"), "examBodies", List.of(), "remarks", "verified")).expect(200).json();
        assertThat(approved.get("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.get("decisions").findValuesAsText("action")).containsExactly("APPLIED", "REVIEW_STARTED", "APPROVED");

        // the same session now carries the new permission (re-read every request)
        createQuestion(applicant, "CS", "Algorithms", version("SINGLE_CORRECT", "EASY", 1, 0, single("Approved CS question", "A"))).expect(201);
        // ... but only for the subject that was authorised
        assertThat(createQuestion(applicant, "PHY", "Optics", version("SINGLE_CORRECT", "EASY", 1, 0, single("Physics?", "A")))
                .expect(403).code()).isEqualTo("SUBJECT_NOT_AUTHORISED");
        // a setter cannot moderate, review papers or approve releases
        get("/api/vault/papers", applicant).expect(403);
        post("/api/vault/key-ceremonies/1/approvals", applicant, json("decision", "APPROVE")).expect(403);
    }

    @Test
    @DisplayName("suspension ends sessions immediately; reinstatement restores access; revocation is final")
    void suspendReinstateRevoke() throws Exception {
        String email = uniqueEmail("susp");
        String token = approvedStaff(email, List.of("QUESTION_SETTER"), List.of("GA"), List.of(), List.of("English"));
        long id = jdbc.queryForObject("select id from pv_staff where email = ?", Long.class, email);
        String admin = admin();
        assertThat(post("/api/admin/staff/" + id + "/suspend", admin, json("remarks", "")).expect(400).code()).isEqualTo("REASON_REQUIRED");
        post("/api/admin/staff/" + id + "/suspend", admin, json("remarks", "investigation")).expect(200);
        get("/api/staff/me", token).expect(401);
        assertThat(post("/api/staff/auth/login", null, json("email", email, "password", STAFF_PASSWORD)).expect(403).code())
                .isEqualTo("STAFF_ACCESS_SUSPENDED");
        post("/api/admin/staff/" + id + "/reinstate", admin, json("remarks", "cleared")).expect(200);
        String again = post("/api/staff/auth/login", null, json("email", email, "password", STAFF_PASSWORD)).expect(200).text("token");
        createQuestion(again, "GA", "Verbal", version("SINGLE_CORRECT", "EASY", 1, 0, single("After reinstatement", "B"))).expect(201);
        post("/api/admin/staff/" + id + "/revoke", admin, json("remarks", "left the panel")).expect(200);
        get("/api/staff/me", again).expect(401);
        assertThat(post("/api/admin/staff/" + id + "/reinstate", admin, json("remarks", "x")).expect(409).code()).isEqualTo("INVALID_TRANSITION");
        assertThat(get("/api/admin/staff/" + id, admin).expect(200).json().get("roles").findValuesAsText("active")).containsOnly("false");
    }

    @Test
    @DisplayName("application validation, duplicate e-mail and rejection with a reason")
    void validationAndRejection() throws Exception {
        assertThat(post("/api/staff/applications", null, json("fullName", "X", "email", "bad", "phone", "123", "password", "weak",
                "requestedRole", "EXAM_BODY_ADMIN", "expertise", List.of(), "languages", List.of(), "documents", List.of()))
                .expect(400).json().at("/details/errors").size()).isGreaterThanOrEqualTo(5);
        String email = uniqueEmail("dup");
        long id = apply(email, "TRANSLATOR", List.of("GA"), List.of("English", "Tamil"));
        assertThat(post("/api/staff/applications", null, json("fullName", "Dup", "email", email, "phone", "9876501111", "password", STAFF_PASSWORD,
                "requestedRole", "TRANSLATOR", "qualifications", "M.A.", "expertise", List.of("GA"), "languages", List.of("English", "Tamil"),
                "documents", List.of(json("docType", "DEGREE", "fileName", "d.pdf", "contentType", "application/pdf", "base64", "JVBERi0=")))).expect(409).code())
                .isEqualTo("STAFF_EXISTS");
        String admin = admin();
        assertThat(post("/api/admin/staff/" + id + "/reject", admin, json("remarks", " ")).expect(400).code()).isEqualTo("REASON_REQUIRED");
        assertThat(post("/api/admin/staff/" + id + "/reject", admin, json("remarks", "insufficient experience")).expect(200).text("status")).isEqualTo("REJECTED");
        // the system administrator can inspect documents; documents are verified by the (mock) verification service
        JsonNode detail = get("/api/admin/staff/" + id, admin).expect(200).json();
        assertThat(detail.at("/documents/0/verificationStatus").asText()).isEqualTo("VERIFIED_SIMULATED");
        assertThat(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/admin/staff/" + id + "/documents/" + detail.at("/documents/0/id").asLong()).header("Authorization", "Bearer " + admin))
                .andReturn().getResponse().getContentAsByteArray()).startsWith("%PDF".getBytes());
    }

    @Test
    @DisplayName("candidates, staff and administrators stay in their own realms")
    void realmsAreSeparate() throws Exception {
        String setter = staff("setter.cs");
        get("/api/admin/staff", setter).expect(403);
        get("/api/candidates/me", setter).expect(403);
        String candidate = login("ananya.iyer@noep.test", "Demo@12345");
        get("/api/vault/questions", candidate).expect(403);
        get("/api/staff/me", candidate).expect(403);
        String examAdminSa1 = adminLogin("examadmin", "Exam@12345");
        get("/api/admin/staff", examAdminSa1).expect(403); // only the system administrator manages staff
        get("/api/vault/questions", null).expect(401);
    }
}
