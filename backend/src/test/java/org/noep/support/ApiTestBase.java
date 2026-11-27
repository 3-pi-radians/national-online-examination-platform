package org.noep.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.noep.common.ratelimit.RateLimiter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;


/**
 * Full-stack API tests: real Spring context, real security, H2 database with Flyway + demo seed data,
 * and SA4 mock providers (webhooks are delivered over HTTP to the random port).
 * Each test class gets a fresh database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class ApiTestBase {

    public static final String OTP = "123456";
    public static final String PASSWORD = "Strong@Pass123";
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected RateLimiter rateLimiter;

    @BeforeEach
    void resetLimits() {
        rateLimiter.reset();
    }

    // ---------------- HTTP helpers ----------------

    protected Response call(MockHttpServletRequestBuilder req, String token, Object body) throws Exception {
        if (token != null) {
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : mapper.writeValueAsString(body));
        }
        MvcResult r = mvc.perform(req).andReturn();
        String content = r.getResponse().getContentAsString();
        return new Response(r.getResponse().getStatus(), content.isEmpty() ? mapper.createObjectNode() : mapper.readTree(content));
    }

    protected Response get(String url, String token) throws Exception {
        return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url), token, null);
    }

    protected Response post(String url, String token, Object body) throws Exception {
        return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url), token, body);
    }

    protected Response put(String url, String token, Object body) throws Exception {
        return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url), token, body);
    }

    public record Response(int status, JsonNode json) {
        public Response expect(int expected) {
            assertThat(status).as("HTTP status, body=%s", json).isEqualTo(expected);
            return this;
        }

        public String code() {
            return json.path("code").asText();
        }

        public String text(String field) {
            return json.path(field).asText();
        }
    }

    // ---------------- registration ----------------

    protected static String uniqueMobile() {
        return "9" + String.format("%09d", 300000000 + SEQ.incrementAndGet() * 7);
    }

    protected Response startRegistration(String identityNumber, String mobile, String email) throws Exception {
        return post("/api/registration", null, json("mobile", mobile, "email", email, "identityNumber", identityNumber,
                "consentToVerification", true));
    }

    /** DigiLocker consent screen decision (mock external system). Returns code or null. */
    protected JsonNode consent(String authorizationUrl, String decision, String simulate) throws Exception {
        String requestId = authorizationUrl.substring(authorizationUrl.lastIndexOf('/') + 1);
        return post("/mock-gateway/digilocker/requests/" + requestId + "/decision", null,
                simulate == null ? json("decision", decision) : json("decision", decision, "simulate", simulate)).expect(200).json();
    }

    public record Registered(String neid, String token, String email) {}

    /** Complete one-time registration for a synthetic persona and log in. */
    protected Registered register(String identityNumber, String category, boolean pwd) throws Exception {
        String email = "cand" + SEQ.incrementAndGet() + "@test.noep";
        String rid = startRegistration(identityNumber, uniqueMobile(), email).expect(201).text("registrationId");
        post("/api/registration/" + rid + "/verify-otp", null, json("otp", OTP)).expect(200);
        JsonNode auth = post("/api/registration/" + rid + "/digilocker/authorize", null, null).expect(200).json();
        JsonNode decision = consent(auth.get("authorizationUrl").asText(), "ALLOW", null);
        post("/api/registration/" + rid + "/digilocker/callback", null,
                json("state", auth.get("state").asText(), "code", decision.get("code").asText())).expect(200);
        String neid = post("/api/registration/" + rid + "/complete", null, json("confirmProfile", true, "category", category,
                "pwd", pwd, "password", PASSWORD, "acceptTerms", true, "notificationConsent", true)).expect(200).text("neid");
        return new Registered(neid, login(neid, PASSWORD), email);
    }

    protected String login(String loginId, String password) throws Exception {
        return post("/api/auth/login", null, json("loginId", loginId, "password", password)).expect(200).text("token");
    }

    protected String adminLogin(String username, String password) throws Exception {
        return post("/api/admin/auth/login", null, json("loginId", username, "password", password)).expect(200).text("token");
    }

    // ---------------- application helpers ----------------

    protected long examId(String code) throws Exception {
        for (JsonNode e : get("/api/exams", null).expect(200).json()) {
            if (e.get("code").asText().equals(code)) {
                return e.get("id").asLong();
            }
        }
        Long id = jdbc.queryForObject("select id from examination where code = ?", Long.class, code);
        return id;
    }

    protected long createApplication(String token, String examCode, String qualification) throws Exception {
        return post("/api/applications", token, json("examId", examId(examCode), "examLanguage", "English",
                "declaredQualification", qualification)).expect(201).json().get("id").asLong();
    }

    protected JsonNode fetchDocuments(String token, long appId) throws Exception {
        JsonNode auth = post("/api/applications/" + appId + "/documents/authorize", token, null).expect(200).json();
        JsonNode decision = consent(auth.get("authorizationUrl").asText(), "ALLOW", null);
        return post("/api/applications/" + appId + "/documents/callback", token,
                json("state", auth.get("state").asText(), "code", decision.get("code").asText())).expect(200).json();
    }

    protected JsonNode evaluate(String token, long appId) throws Exception {
        return post("/api/applications/" + appId + "/eligibility", token, null).expect(200).json();
    }

    /** Documents → eligibility (expect ELIGIBLE) → first two cities → fee. Returns the application detail. */
    protected JsonNode prepareForPayment(String token, long appId) throws Exception {
        fetchDocuments(token, appId);
        JsonNode d = evaluate(token, appId);
        assertThat(d.get("status").asText()).as("eligibility: %s", d.get("eligibility")).isEqualTo("ELIGIBLE");
        var cities = mapper.createArrayNode();
        cities.add(d.get("availableCities").get(0).get("id").asLong());
        cities.add(d.get("availableCities").get(1).get("id").asLong());
        put("/api/applications/" + appId + "/city-preferences", token, mapper.createObjectNode().set("cityIds", cities)).expect(200);
        return post("/api/applications/" + appId + "/fee", token, null).expect(200).json();
    }

    protected JsonNode createOrder(String token, long appId, String key) throws Exception {
        MockHttpServletRequestBuilder req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/applications/" + appId + "/payments").header("Idempotency-Key", key);
        return call(req, token, null).expect(201).json();
    }

    protected JsonNode pay(String providerOrderId, String outcome, String webhookMode) throws Exception {
        return post("/mock-gateway/payments/orders/" + providerOrderId + "/pay", null,
                json("method", "UPI", "outcome", outcome, "webhookMode", webhookMode)).expect(200).json();
    }

    protected Object json(Object... kv) {
        var node = mapper.createObjectNode();
        for (int i = 0; i < kv.length; i += 2) {
            node.set((String) kv[i], mapper.valueToTree(kv[i + 1]));
        }
        return node;
    }

    protected int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
