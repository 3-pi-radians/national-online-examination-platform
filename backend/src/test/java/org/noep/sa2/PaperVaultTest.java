package org.noep.sa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.VaultTestBase;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA2 – blueprints, paper assembly, review, freezing and the encrypted vault")
class PaperVaultTest extends VaultTestBase {

    @Test
    @DisplayName("SA1 exam configuration is received through the contract and validated")
    void examConfigurationFromSa1() throws Exception {
        String admin = staff("examadmin.gate");
        JsonNode results = post("/api/vault/exams/sync", admin, null).expect(200).json();
        assertThat(results.findValuesAsText("examCode")).contains("GATE-27", "JEE-MAIN-27");
        assertThat(results.findValuesAsText("examCode")).doesNotContain("SSC-CGL-27"); // other exam body
        JsonNode gate = get("/api/vault/exams/GATE-27", admin).expect(200).json();
        assertThat(gate.at("/configuration/papers").findValuesAsText("code")).contains("CS", "ME", "CE");
        assertThat(gate.at("/configuration/shifts").size()).isEqualTo(2);
        // the SSC administrator is not authorised for GATE
        assertThat(post("/api/vault/exams/GATE-27/sync", staff("examadmin.ssc"), null).expect(403).code()).isEqualTo("EXAM_BODY_NOT_AUTHORISED");
        // the HTTP form of the contract is available to SA2 staff with the sync permission, not to candidates
        get("/api/integration/sa1/exam-configurations/GATE-27", admin).expect(200);
        get("/api/integration/sa1/exam-configurations", login("ananya.iyer@noep.test", "Demo@12345")).expect(403);
    }

    @Test
    @DisplayName("blueprint validation, automatic assembly of equivalent sets and insufficient-bank errors")
    void blueprintsAndAutoAssembly() throws Exception {
        String admin = staff("examadmin.gate");
        JsonNode bad = post("/api/vault/blueprints", admin, json("name", "Bad", "examCode", "GATE-27", "paperCode", "CS", "template", false,
                "spec", json("durationMinutes", 60, "totalMarks", 99, "sets", 1, "sections", List.of(json("code", "A", "title", "A",
                        "subjectCode", "CS", "questionTypes", List.of("SHORT_ANSWER"), "count", 2, "attempt", 3, "marksPerQuestion", 5,
                        "negativeMarks", 1, "difficulty", json("EASY", 1)))))).expect(201).json();
        assertThat(bad.at("/versions/0/valid").asBoolean()).isFalse();
        assertThat(bad.at("/versions/0/problems").toString()).contains("attempt", "negative marking", "difficulty distribution", "total marks");
        assertThat(post("/api/vault/papers/auto", admin, json("blueprintVersionId", bad.at("/versions/0/id").asLong())).expect(422).code())
                .isEqualTo("BLUEPRINT_INVALID");

        // malformed topic counts (e.g. "Topic:CN") are reported as validation problems, not a server error
        com.fasterxml.jackson.databind.node.ObjectNode badTopics = mapper.createObjectNode();
        badTopics.putNull("CN");
        JsonNode topics = post("/api/vault/blueprints", admin, json("name", "Bad topics", "examCode", "GATE-27", "paperCode", "DA", "template", false,
                "spec", json("durationMinutes", 90, "totalMarks", 2, "sets", 1, "sections", List.of(json("code", "A", "title", "CS",
                        "subjectCode", "GA", "questionTypes", List.of("SINGLE_CORRECT"), "count", 2, "marksPerQuestion", 1, "negativeMarks", 0,
                        "topics", badTopics))))).expect(201).json();
        assertThat(topics.at("/versions/0/valid").asBoolean()).isFalse();
        assertThat(topics.at("/versions/0/problems").toString()).contains("whole-number count");

        JsonNode huge = post("/api/vault/blueprints", admin, json("name", "Too big", "examCode", "GATE-27", "paperCode", "CS", "template", false,
                "spec", json("durationMinutes", 60, "totalMarks", 100, "sets", 1, "sections", List.of(json("code", "A", "title", "NAT",
                        "subjectCode", "CS", "questionTypes", List.of("NUMERICAL"), "count", 50, "marksPerQuestion", 2, "negativeMarks", 0))))).expect(201).json();
        JsonNode err = post("/api/vault/papers/auto", admin, json("blueprintVersionId", huge.at("/versions/0/id").asLong())).expect(422).json();
        assertThat(err.get("code").asText()).isEqualTo("INSUFFICIENT_QUESTIONS");
        assertThat(err.at("/details/errors/0").asText()).contains("needs 50 questions");

        JsonNode paper = post("/api/vault/papers/auto", admin, json("blueprintVersionId", gateBlueprintVersionId(admin), "seed", 11)).expect(201).json();
        JsonNode v = paper.at("/versions/0");
        assertThat(v.get("sets").size()).isEqualTo(2);
        assertThat(v.get("structureProblems").size()).isZero();
        Set<Long> setA = new HashSet<>(), setB = new HashSet<>();
        for (JsonNode sec : v.at("/sets/0/sections")) sec.get("items").forEach(i -> setA.add(i.get("questionId").asLong()));
        for (JsonNode sec : v.at("/sets/1/sections")) sec.get("items").forEach(i -> setB.add(i.get("questionId").asLong()));
        assertThat(setA).hasSize(11).doesNotContainAnyElementsOf(setB); // 2+4+2+3 questions, no repetition across sets
        JsonNode secB = v.at("/sets/0/sections/1");
        assertThat(secB.get("items").findValuesAsText("difficulty")).containsExactlyInAnyOrder("EASY", "MEDIUM", "MEDIUM", "HARD");
        assertThat(secB.get("items").findValuesAsText("topic")).contains("Algorithms");
        assertThat(v.get("totalMarks").asDouble()).isEqualTo(24.0);
    }

    @Test
    @DisplayName("manual paper: approved questions only, no duplicates, creator cannot approve, answer key kept apart")
    void manualPaperAndReview() throws Exception {
        String admin = staff("examadmin.gate");
        JsonNode p = post("/api/vault/papers/manual", admin, json("examCode", "GATE-27", "paperCode", "ME", "title", "ME practice", "durationMinutes", 60,
                "sets", 1, "sections", List.of(json("code", "A", "title", "Aptitude")))).expect(201).json();
        long v = p.at("/versions/0/id").asLong();
        assertThat(post("/api/vault/paper-versions/" + v + "/submit", admin, null).expect(422).code()).isEqualTo("PAPER_INCOMPLETE");
        JsonNode approved = get("/api/vault/questions?scope=approved&subject=GA", admin).expect(200).json().get("items");
        long q1 = latestApprovedVersion(admin, approved.get(0).get("id").asLong());
        post("/api/vault/paper-versions/" + v + "/items", admin, json("setLabel", "A", "sectionCode", "A", "questionVersionId", q1)).expect(200);
        assertThat(post("/api/vault/paper-versions/" + v + "/items", admin, json("setLabel", "A", "sectionCode", "A", "questionVersionId", q1))
                .expect(409).code()).isEqualTo("DUPLICATE_QUESTION");
        long draftVersion = jdbc.queryForObject("select min(id) from pv_question_version where status = 'DRAFT'", Long.class);
        assertThat(post("/api/vault/paper-versions/" + v + "/items", admin, json("setLabel", "A", "sectionCode", "A", "questionVersionId", draftVersion))
                .expect(409).code()).isEqualTo("QUESTION_NOT_APPROVED");

        JsonNode candidateView = get("/api/vault/paper-versions/" + v + "/preview?set=A", admin).expect(200).json();
        assertThat(candidateView.toString()).doesNotContain("\"correct\"");
        JsonNode key = get("/api/vault/paper-versions/" + v + "/preview?set=A&answers=true", admin).expect(200).json();
        assertThat(key.at("/sections/0/answers/0/key/correct").isMissingNode()).isFalse();

        post("/api/vault/paper-versions/" + v + "/submit", admin, null).expect(200);
        // the creator cannot review; a reviewer from another exam body cannot either
        String both = approvedStaff(uniqueEmail("assembler"), List.of("EXAM_BODY_ADMIN", "PAPER_REVIEWER"), List.of(), List.of("GATE"), List.of("English"));
        JsonNode own = post("/api/vault/papers/manual", both, json("examCode", "GATE-27", "paperCode", "CE", "durationMinutes", 60, "sets", 1,
                "sections", List.of(json("code", "A", "title", "A")))).expect(201).json();
        long ownV = own.at("/versions/0/id").asLong();
        post("/api/vault/paper-versions/" + ownV + "/items", both, json("setLabel", "A", "sectionCode", "A", "questionVersionId", q1)).expect(200);
        post("/api/vault/paper-versions/" + ownV + "/submit", both, null).expect(200);
        assertThat(post("/api/vault/paper-versions/" + ownV + "/review/claim", both, null).expect(403).code()).isEqualTo("SELF_APPROVAL_FORBIDDEN");

        String reviewer = staff("reviewer");
        assertThat(post("/api/vault/paper-versions/" + v + "/review", reviewer, json("decision", "APPROVE")).expect(409).code()).isEqualTo("NOT_CLAIMED");
        post("/api/vault/paper-versions/" + v + "/review/claim", reviewer, null).expect(200);
        post("/api/vault/paper-versions/" + v + "/review", reviewer, json("decision", "REJECT", "comment", "Add instructions")).expect(200);
        post("/api/vault/paper-versions/" + v + "/reopen", admin, null).expect(200);
        post("/api/vault/paper-versions/" + v + "/submit", admin, null).expect(200);
        post("/api/vault/paper-versions/" + v + "/review/claim", reviewer, null).expect(200);
        JsonNode ok = post("/api/vault/paper-versions/" + v + "/review", reviewer, json("decision", "APPROVE", "comment", "fine")).expect(200).json();
        assertThat(ok.at("/versions/0/history").findValuesAsText("action"))
                .containsSubsequence("SUBMITTED", "REVIEW_STARTED", "REJECTED", "REOPENED", "SUBMITTED", "REVIEW_STARTED", "APPROVED");
        // only the exam-body administrator freezes; frozen content is immutable
        post("/api/vault/paper-versions/" + v + "/freeze", reviewer, null).expect(403);
        JsonNode frozen = post("/api/vault/paper-versions/" + v + "/freeze", admin, null).expect(200).json();
        assertThat(frozen.at("/versions/0/contentHash").asText()).hasSize(64);
        assertThat(frozen.at("/versions/0/contentVisible").asBoolean()).isFalse();
        assertThat(post("/api/vault/paper-versions/" + v + "/items", admin, json("setLabel", "A", "sectionCode", "A", "questionVersionId", q1))
                .expect(409).code()).isEqualTo("PAPER_LOCKED");
        assertThat(get("/api/vault/paper-versions/" + v + "/preview?set=A", admin).expect(403).code()).isEqualTo("SEALED");
        // a change requires a new version that goes through review again
        JsonNode nv = post("/api/vault/papers/" + p.at("/summary/id").asLong() + "/versions", admin, null).expect(200).json();
        assertThat(nv.get("versions").findValuesAsText("status")).containsExactly("SUPERSEDED", "DRAFT");
    }

    @Test
    @DisplayName("sealing really encrypts; authorised decryption verifies integrity; tampering and wrong keys are detected")
    void vaultEncryption() throws Exception {
        long v = encryptedGatePaper(21);
        String admin = staff("examadmin.gate");
        JsonNode objects = get("/api/vault/paper-versions/" + v + "/objects", admin).expect(200).json();
        assertThat(objects.size()).isEqualTo(4); // 2 sets × (question paper + answer key)
        assertThat(objects.findValuesAsText("compartment")).containsOnly("PAPERS", "ANSWER_KEYS");
        assertThat(new HashSet<>(objects.findValuesAsText("keyRef"))).hasSize(4); // a separate data key per document
        assertThat(objects.findValuesAsText("kmsAlias")).contains("sa2-papers", "sa2-answer-keys");

        JsonNode paper = get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", admin).expect(200).json();
        String stem = paper.at("/sections/1/questions/0/content/stem").asText();
        assertThat(stem).isNotBlank();
        // ciphertext in the database does not contain the plaintext
        List<byte[]> blobs = jdbc.query("select ciphertext from pv_vault_object where paper_version_id = ?", (rs, i) -> rs.getBytes(1), v);
        blobs.forEach(b -> assertThat(new String(b, StandardCharsets.ISO_8859_1)).doesNotContain(stem).doesNotContain("\"correct\""));
        assertThat(paper.get("document").asText()).isEqualTo("QUESTION_PAPER");
        assertThat(paper.toString()).doesNotContain("\"correct\"").doesNotContain("modelAnswer");
        assertThat(post("/api/vault/paper-versions/" + v + "/verify", admin, null).expect(200).json().get("verified").asInt()).isEqualTo(4);

        // unauthorised roles cannot read sealed content; answer keys stay sealed before release
        get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", staff("reviewer")).expect(403);
        get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", staff("custodian1")).expect(403);
        get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", staff("examadmin.ssc")).expect(403);
        assertThat(get("/api/vault/paper-versions/" + v + "/answer-key?set=A", admin).expect(403).code()).isEqualTo("ANSWER_KEY_SEALED");

        // master-key rotation re-wraps data keys; content still decrypts
        JsonNode rot = post("/api/vault/keys/sa2-papers/rotate", admin, null).expect(200).json();
        assertThat(rot.get("rewrapped").asInt()).isGreaterThan(0);
        get("/api/vault/paper-versions/" + v + "/sealed-paper?set=B", admin).expect(200);

        // tampered ciphertext is rejected (hash and GCM tag) and audited
        byte[] ct = jdbc.queryForObject("select ciphertext from pv_vault_object where paper_version_id = ? and object_type = 'QUESTION_PAPER' and set_label = 'A'",
                byte[].class, v);
        ct[ct.length / 2] ^= 0x01;
        jdbc.update("update pv_vault_object set ciphertext = ? where paper_version_id = ? and object_type = 'QUESTION_PAPER' and set_label = 'A'", ct, v);
        assertThat(get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", admin).expect(409).code()).isEqualTo("VAULT_INTEGRITY_FAILURE");
        // even with a recomputed hash the GCM tag catches it
        jdbc.update("update pv_vault_object set ciphertext_sha256 = ? where paper_version_id = ? and object_type = 'QUESTION_PAPER' and set_label = 'A'",
                java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(ct)), v);
        assertThat(get("/api/vault/paper-versions/" + v + "/sealed-paper?set=A", admin).expect(409).code()).isEqualTo("VAULT_INTEGRITY_FAILURE");
        // a wrapped key swapped from another document does not unwrap (context-bound)
        jdbc.update("update pv_key_reference set wrapped_key = (select k2.wrapped_key from pv_key_reference k2 join pv_vault_object o2 on o2.key_reference_id = k2.id "
                + "where o2.paper_version_id = ? and o2.object_type = 'QUESTION_PAPER' and o2.set_label = 'A') where id = (select key_reference_id from pv_vault_object "
                + "where paper_version_id = ? and object_type = 'QUESTION_PAPER' and set_label = 'B')", v, v);
        assertThat(get("/api/vault/paper-versions/" + v + "/sealed-paper?set=B", admin).expect(409).code()).isEqualTo("VAULT_INTEGRITY_FAILURE");
        assertThat(jdbc.queryForObject("select count(*) from audit_event where action = 'VAULT_INTEGRITY_FAILURE'", Integer.class)).isGreaterThanOrEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from audit_event where action = 'VAULT_PAPER_READ'", Integer.class)).isGreaterThanOrEqualTo(2);
        // plaintext never reaches the audit trail
        assertThat(jdbc.queryForObject("select count(*) from audit_event where details like ?", Integer.class, "%" + stem + "%")).isZero();
    }

    private long latestApprovedVersion(String token, long questionId) throws Exception {
        for (JsonNode ver : get("/api/vault/questions/" + questionId, token).expect(200).json().get("versions")) {
            if (ver.get("status").asText().equals("APPROVED")) return ver.get("id").asLong();
        }
        throw new AssertionError("no approved version");
    }
}
