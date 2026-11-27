package org.noep.sa1;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.ApiTestBase;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Exam application workflow")
class ApplicationFlowTest extends ApiTestBase {

    @Test
    @DisplayName("complete journey: register → apply → documents → eligible → cities → fee → pay → submit → dashboard")
    void successfulApplication() throws Exception {
        Registered r = register("999900000001", "GEN", false);
        long app = createApplication(r.token(), "CUET-UG-27", "CLASS_12");

        JsonNode d = fetchDocuments(r.token(), app);
        assertThat(d.get("documents")).hasSize(2);
        assertThat(d.get("requiredDocuments").findValuesAsText("status")).contains("VERIFIED");
        assertThat(count("select count(*) from education_document_reference where document_ref like 'in.gov.digilocker.%'")).isEqualTo(2);

        d = evaluate(r.token(), app);
        assertThat(d.get("status").asText()).isEqualTo("ELIGIBLE");
        assertThat(d.at("/eligibility/ruleVersionNo").asInt()).isEqualTo(1);
        assertThat(d.at("/eligibility/results").findValuesAsText("outcome")).contains("PASS").doesNotContain("FAIL");

        JsonNode fee = prepareForPayment(r.token(), app);
        assertThat(fee.at("/fee/finalFeePaise").asLong()).isEqualTo(100000);
        assertThat(fee.get("nextStep").asText()).isEqualTo("PAY");

        // cannot submit before paying
        assertThat(post("/api/applications/" + app + "/submit", r.token(), null).expect(422).code()).isEqualTo("SUBMISSION_BLOCKED");

        JsonNode order = createOrder(r.token(), app, "key-success-0001");
        pay(order.get("providerOrderId").asText(), "SUCCESS", "NORMAL");
        assertThat(get("/api/payments/" + order.get("orderRef").asText(), r.token()).expect(200).text("status")).isEqualTo("PAID");

        JsonNode submitted = post("/api/applications/" + app + "/submit", r.token(), null).expect(200).json();
        assertThat(submitted.get("status").asText()).isEqualTo("SUBMITTED");
        String appNo = submitted.get("applicationNumber").asText();
        assertThat(appNo).startsWith("NOEP-").contains("CUETUG27").isNotEqualTo(r.neid());
        assertThat(submitted.get("neid").asText()).isEqualTo(r.neid());
        assertThat(submitted.get("submittedAt").asText()).isNotBlank();

        JsonNode list = get("/api/applications", r.token()).expect(200).json();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("applicationNumber").asText()).isEqualTo(appNo);
        assertThat(list.get(0).get("status").asText()).isEqualTo("SUBMITTED");

        // submission is idempotent and locks the application
        assertThat(post("/api/applications/" + app + "/submit", r.token(), null).expect(200).text("applicationNumber")).isEqualTo(appNo);
        post("/api/applications/" + app + "/eligibility", r.token(), null).expect(409);

        // notifications were sent for submission
        assertThat(count("select count(*) from notification n join candidate_profile p on n.candidate_id = p.id where p.neid = ? and template_code = 'APPLICATION_SUBMITTED'", r.neid()))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("closed application window and unpublished exams are rejected")
    void windowClosed() throws Exception {
        String token = login("ananya.iyer@noep.test", "Demo@12345");
        var res = post("/api/applications", token, json("examId", examId("STATE-TET-26"), "examLanguage", "English",
                "declaredQualification", "GRADUATION")).expect(422);
        assertThat(res.code()).isEqualTo("APPLICATION_WINDOW_CLOSED");
        long draft = jdbc.queryForObject("select id from examination where code = 'NURSING-27'", Long.class);
        post("/api/applications", token, json("examId", draft, "examLanguage", "English", "declaredQualification", "CLASS_12")).expect(404);
        post("/api/applications", token, json("examId", examId("IBPS-PO-27"), "examLanguage", "Klingon",
                "declaredQualification", "GRADUATION")).expect(400);
    }

    @Test
    @DisplayName("duplicate application for the same exam is prevented")
    void duplicateApplication() throws Exception {
        String token = login("vikram.rao@noep.test", "Demo@12345");
        long first = createApplication(token, "SSC-CGL-27", "GRADUATION");
        var res = post("/api/applications", token, json("examId", examId("SSC-CGL-27"), "examLanguage", "Hindi",
                "declaredQualification", "GRADUATION")).expect(409);
        assertThat(res.code()).isEqualTo("DUPLICATE_APPLICATION");
        assertThat(res.json().at("/details/applicationId").asLong()).isEqualTo(first);
    }

    @Test
    @DisplayName("invalid city preferences are rejected; valid ones are saved in priority order and can be changed")
    void cityPreferences() throws Exception {
        Registered r = register("999900000002", "GEN", false);
        long app = createApplication(r.token(), "SSC-CGL-27", "GRADUATION");
        fetchDocuments(r.token(), app);
        JsonNode d = evaluate(r.token(), app);
        assertThat(d.get("status").asText()).isEqualTo("ELIGIBLE");
        long c1 = d.at("/availableCities/0/id").asLong();
        long c2 = d.at("/availableCities/1/id").asLong();
        long c3 = d.at("/availableCities/2/id").asLong();
        long c4 = d.at("/availableCities/3/id").asLong();
        long otherExamCity = jdbc.queryForObject("select min(c.id) from exam_city c join examination e on c.exam_id = e.id where e.code = 'IBPS-PO-27'", Long.class);
        String url = "/api/applications/" + app + "/city-preferences";

        assertThat(put(url, r.token(), "{\"cityIds\":[" + c1 + "," + c1 + "]}").expect(400).code()).isEqualTo("DUPLICATE_CITY");
        assertThat(put(url, r.token(), "{\"cityIds\":[" + c1 + "," + otherExamCity + "]}").expect(400).code()).isEqualTo("INVALID_CITY");
        assertThat(put(url, r.token(), "{\"cityIds\":[" + c1 + "," + c2 + "," + c3 + "," + c4 + "]}").expect(400).code()).isEqualTo("TOO_MANY_CITIES");
        put(url, r.token(), "{\"cityIds\":[]}").expect(400);

        JsonNode saved = put(url, r.token(), "{\"cityIds\":[" + c3 + "," + c1 + "]}").expect(200).json();
        assertThat(saved.at("/cityPreferences/0/cityId").asLong()).isEqualTo(c3);
        assertThat(saved.at("/cityPreferences/1/priority").asInt()).isEqualTo(2);
        saved = put(url, r.token(), "{\"cityIds\":[" + c2 + "]}").expect(200).json();
        assertThat(saved.get("cityPreferences")).hasSize(1);

        // zero-fee path for this candidate (women are exempt in SSC CGL): no payment transaction is created
        JsonNode fee = post("/api/applications/" + app + "/fee", r.token(), null).expect(200).json();
        assertThat(fee.at("/fee/finalFeePaise").asLong()).isZero();
        assertThat(fee.at("/fee/appliedRule").asText()).isEqualTo("WOMEN_EXEMPT");
        assertThat(fee.get("nextStep").asText()).isEqualTo("CONFIRM_WAIVER");
        createOrderExpect(r.token(), app, 422, "ZERO_FEE");
        post("/api/applications/" + app + "/fee-waiver", r.token(), null).expect(200);
        JsonNode submitted = post("/api/applications/" + app + "/submit", r.token(), null).expect(200).json();
        assertThat(submitted.get("paymentStatus").asText()).isEqualTo("WAIVED");
        assertThat(count("select count(*) from payment_order where application_id = ?", app)).isZero();
    }

    @Test
    @DisplayName("a candidate who is not eligible cannot continue to cities, payment or submission")
    void ineligibleCannotProceed() throws Exception {
        Registered r = register("999900000007", "GEN", false);
        long app = createApplication(r.token(), "CUET-UG-27", "CLASS_12");
        fetchDocuments(r.token(), app);
        JsonNode d = evaluate(r.token(), app);
        assertThat(d.get("status").asText()).isEqualTo("NOT_ELIGIBLE");
        assertThat(d.at("/eligibility/reasons/0").asText()).contains("45%").contains("below");
        long city = d.at("/availableCities/0/id").asLong();
        assertThat(put("/api/applications/" + app + "/city-preferences", r.token(), "{\"cityIds\":[" + city + "]}").expect(422).code())
                .isEqualTo("NOT_ELIGIBLE");
        post("/api/applications/" + app + "/fee", r.token(), null).expect(422);
        createOrderExpect(r.token(), app, 422, "NOT_ELIGIBLE_FOR_PAYMENT");
        post("/api/applications/" + app + "/fee-waiver", r.token(), null).expect(422);
        JsonNode blocked = post("/api/applications/" + app + "/submit", r.token(), null).expect(422).json();
        assertThat(blocked.at("/details/blockers").toString()).contains("Eligibility has not been established");
    }

    @Test
    @DisplayName("age limit failure (with seeded attempt history for attempt-limit failure)")
    void ageAndAttemptFailures() throws Exception {
        Registered rohan = register("999900000003", "GEN", false);
        long app = createApplication(rohan.token(), "SSC-CGL-27", "GRADUATION");
        fetchDocuments(rohan.token(), app);
        JsonNode d = evaluate(rohan.token(), app);
        assertThat(d.get("status").asText()).isEqualTo("NOT_ELIGIBLE");
        assertThat(d.at("/eligibility/reasons").toString()).contains("maximum allowed is 32");

        String vikram = login("vikram.rao@noep.test", "Demo@12345");
        long bank = createApplication(vikram, "IBPS-PO-27", "GRADUATION");
        fetchDocuments(vikram, bank);
        d = evaluate(vikram, bank);
        assertThat(d.get("status").asText()).isEqualTo("NOT_ELIGIBLE");
        assertThat(d.at("/eligibility/reasons").toString()).contains("All 4 permitted attempts have been used");
    }

    @Test
    @DisplayName("missing document → manual review → officer approves → candidate can continue")
    void manualReview() throws Exception {
        Registered meera = register("999900000004", "GEN", false);
        long app = createApplication(meera.token(), "CUET-UG-27", "CLASS_12");
        JsonNode docs = fetchDocuments(meera.token(), app);
        assertThat(docs.get("requiredDocuments").toString()).contains("MISSING");
        JsonNode d = evaluate(meera.token(), app);
        assertThat(d.get("status").asText()).isEqualTo("UNDER_REVIEW");
        assertThat(d.at("/eligibility/outcome").asText()).isEqualTo("MANUAL_REVIEW");
        assertThat(d.at("/eligibility/reviewStatus").asText()).isEqualTo("PENDING");
        assertThat(d.at("/eligibility/results").findValuesAsText("outcome")).contains("MISSING");
        post("/api/applications/" + app + "/fee", meera.token(), null).expect(422);

        String reviewer = adminLogin("reviewer", "Review@12345");
        assertThat(get("/api/admin/reviews", reviewer).expect(200).json().findValuesAsText("id")).contains(String.valueOf(app));
        JsonNode reviewed = post("/api/admin/applications/" + app + "/review", reviewer,
                json("decision", "APPROVE", "note", "Class XII marksheet verified offline with the Kerala board")).expect(200).json();
        assertThat(reviewed.get("status").asText()).isEqualTo("ELIGIBLE");
        assertThat(reviewed.at("/eligibility/reviewStatus").asText()).isEqualTo("APPROVED");
        post("/api/admin/applications/" + app + "/review", reviewer, json("decision", "APPROVE", "note", "again")).expect(409);
        assertThat(get("/api/applications/" + app, meera.token()).expect(200).text("nextStep")).isEqualTo("SELECT_CITIES");
    }

    @Test
    @DisplayName("a stored decision keeps the rule version it was evaluated with; re-evaluation uses the new version")
    void ruleVersionChange() throws Exception {
        String ananya = login("ananya.iyer@noep.test", "Demo@12345");
        long app = createApplication(ananya, "IBPS-PO-27", "GRADUATION");
        fetchDocuments(ananya, app);
        JsonNode v1 = evaluate(ananya, app);
        assertThat(v1.get("status").asText()).isEqualTo("ELIGIBLE");
        assertThat(v1.at("/eligibility/ruleVersionNo").asInt()).isEqualTo(1);
        long evaluationId = jdbc.queryForObject("select id from eligibility_evaluation where application_id = ? and is_current = true", Long.class, app);

        String examAdmin = adminLogin("examadmin", "Exam@12345");
        long examId = examId("IBPS-PO-27");
        String stricter = "{\"asOnDate\":\"2026-11-01\",\"rules\":[{\"type\":\"QUALIFICATION\",\"minLevel\":\"GRADUATION\"},"
                + "{\"type\":\"MIN_PERCENTAGE\",\"qualification\":\"GRADUATION\",\"minPercent\":80}]}";
        JsonNode created = post("/api/admin/exams/" + examId + "/rule-versions", examAdmin, json("rulesJson", stricter, "activate", true)).expect(201).json();
        assertThat(created.get("versionNo").asInt()).isEqualTo(2);
        assertThat(created.get("active").asBoolean()).isTrue();

        // the earlier decision is untouched
        assertThat(jdbc.queryForObject("select rule_version_no from eligibility_evaluation where id = ?", Integer.class, evaluationId)).isEqualTo(1);
        assertThat(get("/api/applications/" + app, ananya).expect(200).json().at("/eligibility/ruleVersionNo").asInt()).isEqualTo(1);

        JsonNode v2 = evaluate(ananya, app);
        assertThat(v2.at("/eligibility/ruleVersionNo").asInt()).isEqualTo(2);
        assertThat(v2.get("status").asText()).isEqualTo("NOT_ELIGIBLE");
        assertThat(count("select count(*) from eligibility_evaluation where application_id = ?", app)).isEqualTo(2);
        assertThat(count("select count(*) from eligibility_evaluation where application_id = ? and is_current = true", app)).isEqualTo(1);

        // invalid rule packages are refused
        assertThat(post("/api/admin/exams/" + examId + "/rule-versions", examAdmin, json("rulesJson", "{\"rules\":[]}", "activate", true))
                .expect(400).code()).isEqualTo("RULES_INVALID");

        // restore version 1 so other tests see the original rules
        long v1Id = jdbc.queryForObject("select id from eligibility_rule_version where exam_id = ? and version_no = 1", Long.class, examId);
        post("/api/admin/exams/" + examId + "/rule-versions/" + v1Id + "/activate", examAdmin, null).expect(200);
    }

    @Test
    @DisplayName("DigiLocker document retrieval: cancellation and provider timeout")
    void documentFailures() throws Exception {
        String ananya = login("ananya.iyer@noep.test", "Demo@12345");
        long app = createApplication(ananya, "SSC-CGL-27", "GRADUATION");
        JsonNode a1 = post("/api/applications/" + app + "/documents/authorize", ananya, null).expect(200).json();
        consent(a1.get("authorizationUrl").asText(), "DENY", null);
        assertThat(post("/api/applications/" + app + "/documents/callback", ananya,
                json("state", a1.get("state").asText(), "error", "access_denied")).expect(422).code()).isEqualTo("DIGILOCKER_CONSENT_DENIED");
        JsonNode a2 = post("/api/applications/" + app + "/documents/authorize", ananya, null).expect(200).json();
        JsonNode c2 = consent(a2.get("authorizationUrl").asText(), "ALLOW", "TIMEOUT");
        assertThat(post("/api/applications/" + app + "/documents/callback", ananya,
                json("state", a2.get("state").asText(), "code", c2.get("code").asText())).expect(504).code()).isEqualTo("PROVIDER_TIMEOUT");
        assertThat(post("/api/applications/" + app + "/eligibility", ananya, null).expect(422).code()).isEqualTo("DOCUMENTS_REQUIRED");
        fetchDocuments(ananya, app);
        assertThat(evaluate(ananya, app).get("status").asText()).isEqualTo("ELIGIBLE");
    }

    private void createOrderExpect(String token, long app, int status, String code) throws Exception {
        var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/applications/" + app + "/payments")
                .header("Idempotency-Key", "key-" + System.nanoTime());
        assertThat(call(req, token, null).expect(status).code()).isEqualTo(code);
    }
}
