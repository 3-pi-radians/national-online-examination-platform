package org.noep.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Helpers for SA2 (paper vault) API tests. Seeded staff use the password Staff@12345 and e-mail key@noep.test. */
public abstract class VaultTestBase extends ApiTestBase {

    protected static final String STAFF_PASSWORD = "Staff@12345";
    private static final AtomicInteger N = new AtomicInteger();

    protected String staff(String key) throws Exception {
        return post("/api/staff/auth/login", null, json("email", key + "@noep.test", "password", STAFF_PASSWORD)).expect(200).text("token");
    }

    protected String admin() throws Exception {
        return adminLogin("admin", "Admin@12345");
    }

    protected Response delete(String url, String token) throws Exception {
        return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(url), token, null);
    }

    /** Applies through the public API; returns the new staff id. */
    protected long apply(String email, String role, List<String> expertise, List<String> languages) throws Exception {
        ObjectNode doc = mapper.createObjectNode();
        doc.put("docType", "DEGREE");
        doc.put("fileName", "degree.pdf");
        doc.put("contentType", "application/pdf");
        doc.put("base64", Base64.getEncoder().encodeToString("%PDF-1.4 test".getBytes()));
        ObjectNode body = mapper.createObjectNode();
        body.put("fullName", "Test Staff " + N.incrementAndGet());
        body.put("email", email);
        body.put("phone", "98765" + String.format("%05d", N.get()));
        body.put("password", STAFF_PASSWORD);
        body.put("requestedRole", role);
        body.put("qualifications", "M.Sc.");
        body.put("experienceYears", 5);
        body.set("expertise", mapper.valueToTree(expertise));
        body.set("languages", mapper.valueToTree(languages));
        body.putArray("documents").add(doc);
        return post("/api/staff/applications", null, body).expect(201).json().get("id").asLong();
    }

    /** Applies and gets approved by the system administrator with the given roles and scopes; returns a token. */
    protected String approvedStaff(String email, List<String> roles, List<String> subjects, List<String> bodies, List<String> languages) throws Exception {
        long id = apply(email, roles.contains("QUESTION_SETTER") ? "QUESTION_SETTER" : "MODERATOR", subjects.isEmpty() ? List.of("GA") : subjects, languages);
        String admin = admin();
        post("/api/admin/staff/" + id + "/review", admin, json("remarks", "ok")).expect(200);
        post("/api/admin/staff/" + id + "/approve", admin, json("roles", roles, "subjects", subjects, "examBodies", bodies, "remarks", "ok")).expect(200);
        return post("/api/staff/auth/login", null, json("email", email, "password", STAFF_PASSWORD)).expect(200).text("token");
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "." + System.nanoTime() + "@test.noep";
    }

    // ---------------- questions

    protected ObjectNode single(String stem, String correct) {
        ObjectNode b = mapper.createObjectNode();
        b.put("stem", stem);
        ArrayNode o = b.putArray("options");
        for (String k : List.of("A", "B", "C", "D")) o.addObject().put("key", k).put("text", "Option " + k + " " + stem.hashCode());
        b.put("correct", correct);
        return b;
    }

    protected ObjectNode version(String type, String difficulty, double marks, double neg, JsonNode body) {
        ObjectNode v = mapper.createObjectNode();
        v.put("questionType", type);
        v.put("difficulty", difficulty);
        v.put("marks", marks);
        v.put("negativeMarks", neg);
        v.put("language", "English");
        v.set("body", body);
        return v;
    }

    protected Response createQuestion(String token, String subject, String topic, ObjectNode version) throws Exception {
        ObjectNode r = mapper.createObjectNode();
        r.put("subjectCode", subject);
        r.put("topic", topic);
        r.set("version", version);
        return post("/api/vault/questions", token, r);
    }

    /** Creates, submits and gets a question approved by the seeded moderator; returns the detail. */
    protected JsonNode approvedQuestion(String setter, String subject, String topic, ObjectNode version) throws Exception {
        JsonNode d = createQuestion(setter, subject, topic, version).expect(201).json();
        long qid = d.at("/summary/id").asLong();
        long vid = d.at("/versions/0/id").asLong();
        post("/api/vault/questions/" + qid + "/submit", setter, null).expect(200);
        String mod = staff("moderator");
        post("/api/vault/moderation/question-versions/" + vid + "/claim", mod, null).expect(200);
        return post("/api/vault/moderation/question-versions/" + vid + "/decision", mod, json("decision", "APPROVE")).expect(200).json();
    }

    // ---------------- papers

    protected long gateBlueprintVersionId(String token) throws Exception {
        for (JsonNode b : get("/api/vault/blueprints", token).expect(200).json()) {
            if (b.path("name").asText().endsWith("CS paper pattern")) return b.at("/versions/0/id").asLong();
        }
        throw new AssertionError("seeded GATE blueprint missing");
    }

    /** Auto-assembles a GATE CS paper and takes it to ENCRYPTED; returns the paper version id. */
    protected long encryptedGatePaper(long seed) throws Exception {
        String admin = staff("examadmin.gate");
        JsonNode p = post("/api/vault/papers/auto", admin, json("blueprintVersionId", gateBlueprintVersionId(admin), "title", "Test " + seed, "seed", seed))
                .expect(201).json();
        long v = p.at("/versions/0/id").asLong();
        post("/api/vault/paper-versions/" + v + "/submit", admin, null).expect(200);
        String reviewer = staff("reviewer");
        post("/api/vault/paper-versions/" + v + "/review/claim", reviewer, null).expect(200);
        post("/api/vault/paper-versions/" + v + "/review", reviewer, json("decision", "APPROVE", "comment", "ok")).expect(200);
        post("/api/vault/paper-versions/" + v + "/freeze", admin, null).expect(200);
        post("/api/vault/paper-versions/" + v + "/seal", admin, null).expect(200);
        return v;
    }

    protected long staffId(String key) {
        return jdbc.queryForObject("select id from pv_staff where email = ?", Long.class, key + "@noep.test");
    }
}
