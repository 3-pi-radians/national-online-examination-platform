package org.noep.sa4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.common.util.Hashing;
import org.noep.sa4.evaluation.api.AnswerKeyIntakeApi;
import org.noep.sa4.evaluation.api.AnswerSheetIntakeApi;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA4 – answer sheets, evaluation, moderation, challenges, results and grievances")
class EvaluationLifecycleTest extends ApiTestBase {

    @Autowired AnswerSheetIntakeApi sheetIntake;
    @Autowired AnswerKeyIntakeApi keyIntake;

    static int seq = 0;
    String admin, evaladmin, evaluator1, evaluator2, moderator, expert, grievanceOfficer, official, ananya, vikram;

    @BeforeEach
    void logins() throws Exception {
        admin = adminLogin("admin", "Admin@12345");
        evaladmin = adminLogin("evaladmin", "Eval@12345");
        evaluator1 = adminLogin("evaluator1", "Eval@12345");
        evaluator2 = adminLogin("evaluator2", "Eval@12345");
        moderator = adminLogin("moderator1", "Eval@12345");
        expert = adminLogin("expert1", "Eval@12345");
        grievanceOfficer = adminLogin("grievance1", "Eval@12345");
        official = adminLogin("official1", "Eval@12345");
        ananya = login("ananya.iyer@noep.test", "Demo@12345");
        vikram = login("vikram.rao@noep.test", "Demo@12345");
    }

    // ------------------------------------------------------------------ fixtures

    static final String KEY = """
            {"document":"ANSWER_KEY","paperRef":"PPR-%1$s","paperVersion":1,"examCode":"%1$s","set":"A","durationMinutes":60,"totalMarks":16,
             "sections":[
              {"code":"A","title":"Objective","answers":[
                {"q":1,"type":"SINGLE_CORRECT","evaluation":"AUTO","marks":2,"negativeMarks":0.5,"key":{"correct":"B"}},
                {"q":2,"type":"MULTIPLE_CORRECT","evaluation":"AUTO","marks":2,"negativeMarks":0,"key":{"correct":["A","C"]}},
                {"q":3,"type":"NUMERICAL","evaluation":"AUTO","marks":2,"negativeMarks":0,"key":{"answer":15,"tolerance":0.5}},
                {"q":4,"type":"TRUE_FALSE","evaluation":"AUTO","marks":1,"negativeMarks":0,"key":{"correct":true}},
                {"q":5,"type":"FILL_BLANK","evaluation":"AUTO","marks":1,"negativeMarks":0,"key":{"acceptedAnswers":["7","seven"],"caseSensitive":false}},
                {"q":6,"type":"MATCHING","evaluation":"AUTO","marks":2,"negativeMarks":0,"key":{"pairs":{"1":"b","2":"c"}}},
                {"q":7,"type":"ASSERTION_REASON","evaluation":"AUTO","marks":1,"negativeMarks":0.25,"key":{"correct":"A"}}]},
              {"code":"B","title":"Descriptive","attempt":1,"answers":[
                {"q":1,"type":"SHORT_ANSWER","evaluation":"MANUAL","marks":5,"negativeMarks":0,"key":{"modelAnswer":"Processes own memory; threads share it.","rubric":"2 + 3"}},
                {"q":2,"type":"LONG_ANSWER","evaluation":"MANUAL","marks":5,"negativeMarks":0,"key":{"modelAnswer":"Dijkstra with a heap: O((V+E) log V).","rubric":"5"}}]}]}""";

    static final String PAPER = """
            {"document":"QUESTION_PAPER","set":"A","sections":[
              {"code":"A","questions":[{"q":1,"type":"SINGLE_CORRECT","content":{"stem":"Pick B","options":[{"key":"A","text":"a"},{"key":"B","text":"b"}]}}]},
              {"code":"B","questions":[{"q":1,"type":"SHORT_ANSWER","content":{"stem":"Process vs thread?"}},{"q":2,"type":"LONG_ANSWER","content":{"stem":"Dijkstra?"}}]}]}""";

    String exam() {
        return "EVT" + (100 + ++seq);
    }

    void sendKey(String exam, String keyJson) {
        ObjectNode pkg = mapper.createObjectNode();
        pkg.putArray("sets").add(read(keyJson));
        pkg.putArray("papers").add(read(PAPER));
        String doc = pkg.toString();
        AnswerKeyIntakeApi.Receipt r = keyIntake.receive(new AnswerKeyIntakeApi.KeyPackage("AKX-" + exam + "-" + seq++, exam, "PPR-" + exam, 1, 1, doc,
                Hashing.sha256Hex(doc)));
        assertThat(r.accepted()).as(r.detail()).isTrue();
    }

    JsonNode read(String s) {
        try { return mapper.readTree(s); } catch (Exception e) { throw new RuntimeException(e); }
    }

    String neidOf(String email) {
        return jdbc.queryForObject("select neid from candidate_profile where email = ?", String.class, email);
    }

    /** A synthetic candidate (for ranking volume), returns NEID. */
    String candidate(String category) {
        int n = ++seq;
        String neid = "N9" + String.format("%09d", n);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("insert into candidate_profile (neid, full_name, date_of_birth, gender, category, pwd, email, mobile, identity_hash, "
                        + "masked_identity_ref, identity_verified, profile_source, status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                neid, "Eval Candidate " + n, java.sql.Date.valueOf("2003-03-0" + (1 + n % 8)), "F", category, false, "ev" + n + "@x.test",
                "71000" + String.format("%05d", n), "hash-ev-" + n, "XXXX-XXXX-" + n, true, "SEED", "ACTIVE", now, now);
        return neid;
    }

    /** Builds an SA3-style final answer snapshot and delivers it through the intake contract. */
    AnswerSheetIntakeApi.Receipt sheet(String exam, String neid, String shift, Map<String, Object> answers) {
        String session = "SES-" + exam + "-" + (++seq);
        ObjectNode s = mapper.createObjectNode();
        s.put("contract", "sa3.answer-snapshot.v1");
        s.put("sessionRef", session);
        s.put("candidateNeid", neid);
        s.put("examCode", exam);
        s.put("centreCode", "DEL-001");
        s.put("shiftCode", shift);
        s.put("paperRef", "PPR-" + exam);
        s.put("paperVersion", 1);
        s.put("set", "A");
        s.put("submittedAt", Instant.now().toString());
        s.put("finalSeq", 9);
        s.put("totalQuestions", 9);
        ArrayNode arr = s.putArray("answers");
        for (String q : List.of("A-1", "A-2", "A-3", "A-4", "A-5", "A-6", "A-7", "B-1", "B-2")) {
            ObjectNode a = arr.addObject();
            a.put("questionKey", q);
            a.set("answer", answers.containsKey(q) ? mapper.valueToTree(answers.get(q)) : null);
        }
        String json = s.toString();
        return sheetIntake.receive(new AnswerSheetIntakeApi.Submission(session, neid, exam, 9, json, Hashing.sha256Hex(json)));
    }

    static Map<String, Object> allCorrect() {
        Map<String, Object> m = new HashMap<>();
        m.put("A-1", "B");
        m.put("A-2", List.of("A", "C"));
        m.put("A-3", "15");
        m.put("A-4", true);
        m.put("A-5", "Seven");
        m.put("A-6", Map.of("1", "b", "2", "c"));
        m.put("A-7", "A");
        m.put("B-1", "Processes have their own memory; threads share the process memory.");
        return m;
    }

    JsonNode sheetRow(String exam, String neid) throws Exception {
        for (JsonNode r : get("/api/admin/eval/exams/" + exam + "/sheets", evaladmin).expect(200).json()) if (neid.equals(r.get("neid").asText())) return r;
        throw new AssertionError("no sheet for " + neid);
    }

    String keyRef(String exam) throws Exception {
        return get("/api/admin/eval/keys?exam=" + exam, evaladmin).expect(200).json().get(0).get("keyRef").asText();
    }

    /** Evaluator marks and submits the descriptive answer; the moderator approves. */
    void markAndModerate(String exam, String sheetRef, double marks) throws Exception {
        post("/api/admin/eval/sheets/" + sheetRef + "/assign", evaladmin, json("evaluator", "evaluator1")).expect(200);
        JsonNode mine = get("/api/admin/eval/my/assignments", evaluator1).expect(200).json();
        long id = 0;
        for (JsonNode a : mine) if (a.get("sheetRef").asText().equals(sheetRef)) id = a.get("id").asLong();
        JsonNode open = get("/api/admin/eval/assignments/" + id, evaluator1).expect(200).json();
        long itemId = open.at("/detail/0/itemId").asLong();
        put("/api/admin/eval/assignments/" + id, evaluator1, json("marks", List.of(Map.of("itemId", itemId, "marks", marks, "comment", "ok")), "submit", true)).expect(200);
        post("/api/admin/eval/assignments/" + id + "/moderate", moderator, json("revisions", List.of())).expect(200);
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("answer sheets: hash verified, stored once, incomplete ones flagged, waiting for the key; auto-evaluation with negative marking")
    void receptionAndAutoEvaluation() throws Exception {
        String exam = exam();
        String neid = neidOf("ananya.iyer@noep.test");
        // tampered snapshot is rejected and not stored
        AnswerSheetIntakeApi.Receipt bad = sheetIntake.receive(new AnswerSheetIntakeApi.Submission("SES-X", neid, exam, 1, "{\"a\":1}", "00"));
        assertThat(bad.accepted()).isFalse();
        assertThat(count("select count(*) from ev_answer_sheet where session_ref = 'SES-X'")).isZero();

        Map<String, Object> ans = allCorrect();
        ans.put("A-1", "A");          // wrong → −0.5
        ans.put("A-7", "C");          // wrong → −0.25
        ans.remove("A-4");            // unanswered → 0
        AnswerSheetIntakeApi.Receipt r = sheet(exam, neid, "S1", ans);
        assertThat(r.accepted()).isTrue();
        assertThat(sheetRow(exam, neid).get("status").asText()).isEqualTo("AWAITING_KEY");
        // duplicate delivery of the same session is idempotent
        String session = jdbc.queryForObject("select session_ref from ev_answer_sheet where sheet_ref = ?", String.class, r.receiptRef());
        String snap = jdbc.queryForObject("select snapshot_json from ev_answer_sheet where sheet_ref = ?", String.class, r.receiptRef());
        assertThat(sheetIntake.receive(new AnswerSheetIntakeApi.Submission(session, neid, exam, 9, snap, Hashing.sha256Hex(snap))).receiptRef()).isEqualTo(r.receiptRef());
        assertThat(count("select count(*) from ev_answer_sheet where session_ref = ?", session)).isEqualTo(1);
        // incomplete snapshot is stored as invalid and never evaluated
        String partial = "{\"sessionRef\":\"SES-P\",\"candidateNeid\":\"" + neid + "\",\"examCode\":\"" + exam + "\",\"finalSeq\":1,\"totalQuestions\":9,\"answers\":[]}";
        sheetIntake.receive(new AnswerSheetIntakeApi.Submission("SES-P", neid, exam, 1, partial, Hashing.sha256Hex(partial)));
        assertThat(jdbc.queryForObject("select status from ev_answer_sheet where session_ref = 'SES-P'", String.class)).isEqualTo("INVALID");

        sendKey(exam, KEY.formatted(exam));
        JsonNode row = sheetRow(exam, neid);
        assertThat(row.get("status").asText()).isEqualTo("AWAITING_EVALUATION");   // descriptive answer pending
        // objective: 0 −0.5 +2 +2 +0 +1 +2 −0.25 = 6.25
        assertThat(row.get("objective").decimalValue()).isEqualByComparingTo("6.25");
        JsonNode detail = get("/api/admin/eval/sheets/" + row.get("sheetRef").asText(), evaladmin).expect(200).json();
        Map<String, String> outcome = new HashMap<>();
        detail.get("items").forEach(i -> outcome.put(i.get("questionKey").asText(), i.get("outcome").asText()));
        assertThat(outcome).containsEntry("A-1", "WRONG").containsEntry("A-4", "UNANSWERED").containsEntry("A-6", "CORRECT")
                .containsEntry("B-1", "PENDING").containsEntry("B-2", "UNANSWERED");
        assertThat(count("select count(*) from audit_event where action = 'EV_SHEET_RECEIVED'")).isPositive();
    }

    @Test
    @DisplayName("manual evaluation: scoped assignment, blind marking, validation, moderation with reasons and history, no edits after finalisation")
    void manualEvaluationAndModeration() throws Exception {
        String exam = exam();
        String neid = neidOf("vikram.rao@noep.test");
        String ref = sheet(exam, neid, "S1", allCorrect()).receiptRef();
        sendKey(exam, KEY.formatted(exam));
        // evaluator2 is limited to GATE-27
        assertThat(post("/api/admin/eval/sheets/" + ref + "/assign", evaladmin, json("evaluator", "evaluator2")).expect(422).code()).isEqualTo("EVALUATOR_NOT_ELIGIBLE");
        post("/api/admin/eval/sheets/" + ref + "/assign", evaladmin, json("evaluator", "evaluator1")).expect(200);
        long id = get("/api/admin/eval/my/assignments", evaluator1).expect(200).json().get(0).get("id").asLong();
        for (JsonNode a : get("/api/admin/eval/my/assignments", evaluator1).json()) if (a.get("sheetRef").asText().equals(ref)) id = a.get("id").asLong();
        // others cannot open it; candidates cannot reach staff APIs
        get("/api/admin/eval/assignments/" + id, evaluator2).expect(404);
        get("/api/admin/eval/my/assignments", vikram).expect(403);
        JsonNode open = get("/api/admin/eval/assignments/" + id, evaluator1).expect(200).json();
        assertThat(open.toString()).doesNotContain(neid);                       // blind evaluation
        assertThat(open.at("/detail/0/modelAnswer").asText()).contains("Processes");
        long item = open.at("/detail/0/itemId").asLong();
        assertThat(put("/api/admin/eval/assignments/" + id, evaluator1, json("marks", List.of(Map.of("itemId", item, "marks", 6)), "submit", false)).expect(400).code()).isEqualTo("INVALID_MARKS");
        assertThat(put("/api/admin/eval/assignments/" + id, evaluator1, json("marks", List.of(), "submit", true)).expect(422).code()).isEqualTo("MARKS_MISSING");
        put("/api/admin/eval/assignments/" + id, evaluator1, json("marks", List.of(Map.of("itemId", item, "marks", 3.5, "comment", "partial")), "submit", true)).expect(200);
        assertThat(put("/api/admin/eval/assignments/" + id, evaluator1, json("marks", List.of(Map.of("itemId", item, "marks", 4)), "submit", false)).expect(409).code())
                .isEqualTo("ASSIGNMENT_CLOSED");
        // moderation: a change without a reason is refused; with a reason it is recorded
        assertThat(post("/api/admin/eval/assignments/" + id + "/moderate", moderator, json("revisions", List.of(Map.of("itemId", item, "marks", 4)))).expect(400).code())
                .isEqualTo("REASON_REQUIRED");
        post("/api/admin/eval/assignments/" + id + "/moderate", moderator, json("revisions", List.of(Map.of("itemId", item, "marks", 4, "reason", "Rubric point 2 met")))).expect(200);
        JsonNode d = get("/api/admin/eval/sheets/" + ref, evaladmin).expect(200).json();
        assertThat(d.get("status").asText()).isEqualTo("EVALUATED");
        assertThat(d.get("raw").decimalValue()).isEqualByComparingTo("15");        // 11 objective + 4
        assertThat(d.get("history").findValuesAsText("kind")).contains("EVALUATION", "MODERATION");
        assertThat(d.get("history").findValuesAsText("reason")).contains("Rubric point 2 met");
        assertThat(post("/api/admin/eval/assignments/" + id + "/moderate", moderator, json("revisions", List.of())).expect(409).code()).isEqualTo("NOT_SUBMITTED");
        assertThat(count("select count(*) from audit_event where action = 'EV_MARKS_MODERATED'")).isPositive();
    }

    @Test
    @DisplayName("answer keys and challenges: provisional key, candidate challenge, expert and admin decisions, final key and recalculation")
    void challengesAndRecalculation() throws Exception {
        String exam = exam();
        String ananyaNeid = neidOf("ananya.iyer@noep.test"), vikramNeid = neidOf("vikram.rao@noep.test");
        Map<String, Object> a = allCorrect();
        a.put("A-1", "A");                                // marked wrong by the provisional key
        String ra = sheet(exam, ananyaNeid, "S1", a).receiptRef();
        String rv = sheet(exam, vikramNeid, "S1", allCorrect()).receiptRef();
        sendKey(exam, KEY.formatted(exam));
        String key = keyRef(exam);
        // candidates see nothing until the provisional key is published
        assertThat(get("/api/candidates/me/eval/keys", ananya).expect(200).json().toString()).doesNotContain(exam);
        post("/api/admin/eval/keys/" + key + "/provisional", evaladmin, json("deadline", Instant.now().plusSeconds(3600).toString())).expect(200);
        JsonNode published = null;
        for (JsonNode k : get("/api/candidates/me/eval/keys", ananya).expect(200).json()) if (exam.equals(k.get("examCode").asText())) published = k;
        assertThat(published.get("challengeOpen").asBoolean()).isTrue();
        assertThat(published.toString()).doesNotContain("rubric");
        // challenge: validated, one per question, own paper only
        assertThat(post("/api/candidates/me/eval/challenges", ananya, json("keyRef", key, "questionKey", "A-1", "explanation", "short")).expect(400).code()).isEqualTo("EXPLANATION");
        String pdf = Base64.getEncoder().encodeToString("%PDF-1.4 evidence".getBytes());
        JsonNode ch = post("/api/candidates/me/eval/challenges", ananya, json("keyRef", key, "questionKey", "A-1",
                "explanation", "Option A is also correct according to the standard reference text.", "docName", "ref.pdf",
                "docType", "application/pdf", "docBase64", pdf)).expect(200).json();
        assertThat(ch.get("feeStatus").asText()).isEqualTo("WAIVED");
        assertThat(post("/api/candidates/me/eval/challenges", ananya, json("keyRef", key, "questionKey", "A-1",
                "explanation", "Option A is also correct according to the standard reference text.")).expect(409).code()).isEqualTo("ALREADY_CHALLENGED");
        String chRef = ch.get("challengeRef").asText();
        JsonNode rej = post("/api/candidates/me/eval/challenges", vikram, json("keyRef", key, "questionKey", "A-4",
                "explanation", "The statement is false because a plane mirror has no focus.")).expect(200).json();
        // final key cannot be published while the window is open or challenges are undecided
        assertThat(post("/api/admin/eval/keys/" + key + "/final", evaladmin, null).expect(409).code()).isEqualTo("CHALLENGE_WINDOW_OPEN");
        jdbc.update("update ev_answer_key set challenge_deadline = ? where key_ref = ?", Timestamp.from(Instant.now().minusSeconds(5)), key);
        assertThat(post("/api/admin/eval/keys/" + key + "/final", evaladmin, null).expect(409).code()).isEqualTo("CHALLENGES_PENDING");
        // expert review, then admin decision
        post("/api/admin/eval/challenges/" + chRef + "/assign", evaladmin, json("expert", "expert1")).expect(200);
        post("/api/admin/eval/challenges/" + rej.get("challengeRef").asText() + "/assign", evaladmin, json("expert", "expert1")).expect(200);
        assertThat(new String(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/eval/challenges/" + chRef + "/document")
                .header("Authorization", "Bearer " + expert)).andReturn().getResponse().getContentAsByteArray(), 0, 4)).isEqualTo("%PDF");
        assertThat(post("/api/admin/eval/challenges/" + chRef + "/decide", evaladmin, json("accept", true, "reason", "x")).expect(409).code()).isEqualTo("INVALID_STATE");
        post("/api/admin/eval/challenges/" + chRef + "/recommend", expert, json("accept", true, "reason", "Both A and B are correct",
                "correctedKey", Map.of("correct", List.of("A", "B")))).expect(200);
        post("/api/admin/eval/challenges/" + rej.get("challengeRef").asText() + "/recommend", expert, json("accept", false, "reason", "Focal length is infinite")).expect(200);
        post("/api/admin/eval/challenges/" + chRef + "/decide", evaladmin, json("accept", true, "reason", "Accepted on expert advice")).expect(200);
        post("/api/admin/eval/challenges/" + rej.get("challengeRef").asText() + "/decide", evaladmin, json("accept", false, "reason", "Key stands")).expect(200);
        JsonNode myCh = get("/api/candidates/me/eval/challenges", ananya).expect(200).json();
        assertThat(myCh.get(0).get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(myCh.get(0).toString()).doesNotContain("expert1");
        // final key: new version, Ananya's A-1 recalculated from −0.5 to +2
        BigDecimalHolder before = new BigDecimalHolder(sheetRow(exam, ananyaNeid).get("objective").decimalValue());
        JsonNode fin = post("/api/admin/eval/keys/" + key + "/final", evaladmin, json("note", "after challenges")).expect(200).json();
        assertThat(fin.get("versionNo").asInt()).isEqualTo(2);
        assertThat(fin.get("status").asText()).isEqualTo("FINAL");
        assertThat(sheetRow(exam, ananyaNeid).get("objective").decimalValue()).isEqualByComparingTo(before.v.add(new java.math.BigDecimal("2.5")));
        JsonNode hist = get("/api/admin/eval/sheets/" + ra, evaladmin).expect(200).json().get("history");
        assertThat(hist.findValuesAsText("kind")).contains("RECALCULATION");
        assertThat(get("/api/admin/eval/keys?exam=" + exam, evaladmin).expect(200).json().findValuesAsText("status")).containsExactlyInAnyOrder("FINAL", "SUPERSEDED");
        assertThat(rv).isNotBlank();
    }

    record BigDecimalHolder(java.math.BigDecimal v) {}

    @Test
    @DisplayName("results: readiness checks, normalisation, ranks, cutoffs, approval and publication rights, scorecards, revisions")
    void resultsAndPublication() throws Exception {
        String exam = exam();
        String ananyaNeid = neidOf("ananya.iyer@noep.test"), vikramNeid = neidOf("vikram.rao@noep.test");
        Map<String, Object> weak = allCorrect();
        weak.put("A-2", List.of("A"));
        weak.put("A-6", Map.of("1", "c"));
        String ra = sheet(exam, ananyaNeid, "S1", allCorrect()).receiptRef();
        String rv = sheet(exam, vikramNeid, "S2", weak).receiptRef();
        String sc = candidate("SC");
        String rs = sheet(exam, sc, "S2", weak).receiptRef();
        assertThat(post("/api/admin/eval/exams/" + exam + "/results", evaladmin, null).expect(409).code()).isEqualTo("RESULTS_NOT_READY");
        sendKey(exam, KEY.formatted(exam));
        markAndModerate(exam, ra, 5);
        markAndModerate(exam, rv, 4);
        markAndModerate(exam, rs, 4);
        JsonNode ready = get("/api/admin/eval/exams/" + exam + "/readiness", evaladmin).expect(200).json();
        assertThat(ready.get("ready").asBoolean()).isFalse();
        assertThat(ready.get("problems").toString()).contains("not final").contains("GEN");
        post("/api/admin/eval/keys/" + keyRef(exam) + "/final", evaladmin, null).expect(200);
        put("/api/admin/eval/exams/" + exam + "/config", official, json("normalisationMethod", "PERCENTILE")).expect(403);
        put("/api/admin/eval/exams/" + exam + "/config", evaladmin, json("normalisationMethod", "Z_SCORE", "tieBreak", List.of("OBJECTIVE_MARKS", "FEWER_WRONG"),
                "cutoffs", List.of(Map.of("category", "GEN", "minMarks", 12), Map.of("category", "OBC", "minMarks", 10), Map.of("category", "SC", "minMarks", 8),
                        Map.of("category", "SC", "sectionCode", "B", "minMarks", 4.5)))).expect(200);
        JsonNode v1 = post("/api/admin/eval/exams/" + exam + "/results", evaladmin, json("note", "first")).expect(200).json();
        long id = v1.get("id").asLong();
        assertThat(v1.get("status").asText()).isEqualTo("DRAFT");
        JsonNode merit = get("/api/admin/eval/results/" + id + "/entries", official).expect(200).json();
        assertThat(merit).hasSize(3);
        assertThat(merit.get(0).get("neid").asText()).isEqualTo(ananyaNeid);
        assertThat(merit.get(0).get("rawTotal").decimalValue()).isEqualByComparingTo("16");
        JsonNode scRow = null;
        for (JsonNode e : merit) if (sc.equals(e.get("neid").asText())) scRow = e;
        assertThat(scRow.get("qualified").asBoolean()).isFalse();          // SC section B cutoff 4.5 not met
        assertThat(scRow.get("qualifyNote").asText()).contains("section B");
        assertThat(get("/api/admin/eval/results/" + id + "/entries?category=OBC", evaladmin).expect(200).json().get(0).get("categoryRank").asInt()).isEqualTo(1);
        // candidates see nothing before publication; only RESULT_PUBLISH may approve and publish
        assertThat(get("/api/candidates/me/eval/results", ananya).expect(200).json().toString()).doesNotContain(exam);
        post("/api/admin/eval/results/" + id + "/approve", official, null).expect(403);
        post("/api/admin/eval/results/" + id + "/publish", evaladmin, null).expect(409);
        post("/api/admin/eval/results/" + id + "/approve", evaladmin, null).expect(200);
        post("/api/admin/eval/results/" + id + "/publish", evaladmin, null).expect(200);
        JsonNode mine = null;
        for (JsonNode r : get("/api/candidates/me/eval/results", ananya).expect(200).json()) if (exam.equals(r.get("examCode").asText())) mine = r;
        assertThat(mine.at("/entry/overallRank").asInt()).isEqualTo(1);
        var res = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/candidates/me/eval/results/" + exam + "/scorecard.pdf")
                .header("Authorization", "Bearer " + ananya)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(new String(res.getContentAsByteArray(), 0, 4)).isEqualTo("%PDF");
        // a grievance-driven revision makes the published result stale; a revised version needs a note and supersedes v1
        post("/api/admin/eval/sheets/" + rv + "/revise", moderator, json("questionKey", "B-1", "marks", 5, "reason", "Re-checked")).expect(200);
        assertThat(get("/api/admin/eval/exams/" + exam + "/results", evaladmin).expect(200).json().get(0).get("stale").asBoolean()).isTrue();
        long v2 = post("/api/admin/eval/exams/" + exam + "/results", evaladmin, null).expect(200).json().get("id").asLong();
        post("/api/admin/eval/results/" + v2 + "/approve", evaladmin, null).expect(200);
        assertThat(post("/api/admin/eval/results/" + v2 + "/publish", evaladmin, null).expect(400).code()).isEqualTo("REVISION_NOTE");
        post("/api/admin/eval/results/" + v2 + "/publish", evaladmin, json("note", "Marks revised after re-check")).expect(200);
        assertThat(get("/api/admin/eval/exams/" + exam + "/results", evaladmin).expect(200).json().findValuesAsText("status")).contains("PUBLISHED", "SUPERSEDED");
        assertThat(count("select count(*) from audit_event where action = 'EV_RESULT_PUBLISHED'")).isGreaterThanOrEqualTo(2);
        assertThat(get("/api/admin/eval/reports/cutoffs?exam=" + exam, official).expect(200).json().findValuesAsText("category")).contains("GEN", "OBC", "SC");
    }

    @Test
    @DisplayName("grievances: ownership, assignment, information request and reply, revised marks required before 'marks revised'")
    void grievances() throws Exception {
        String exam = exam();
        String vikramNeid = neidOf("vikram.rao@noep.test");
        String ref = sheet(exam, vikramNeid, "S1", allCorrect()).receiptRef();
        sendKey(exam, KEY.formatted(exam));
        markAndModerate(exam, ref, 2);
        assertThat(post("/api/candidates/me/eval/grievances", ananya, json("examCode", exam, "category", "INCORRECT_MARKS",
                "description", "My descriptive answer was under-marked I believe.")).expect(403).code()).isEqualTo("FORBIDDEN");
        JsonNode g = post("/api/candidates/me/eval/grievances", vikram, json("examCode", exam, "category", "INCORRECT_EVALUATION",
                "description", "My descriptive answer B-1 covers both rubric points but got 2 of 5.")).expect(200).json();
        String gr = g.get("grievanceRef").asText();
        assertThat(g.get("status").asText()).isEqualTo("SUBMITTED");
        get("/api/candidates/me/eval/grievances", ananya).expect(200).json().forEach(x -> assertThat(x.get("grievanceRef").asText()).isNotEqualTo(gr));
        // only the assigned officer (or an evaluation admin) acts on it
        assertThat(post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "REMARK", "text", "x")).expect(404).code()).isEqualTo("NOT_FOUND");
        post("/api/admin/eval/grievances/" + gr + "/assign", evaladmin, json("officer", "grievance1")).expect(200);
        post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "REMARK", "text", "Asked moderator to re-check")).expect(200);
        post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "REQUEST_INFO", "text", "Which page of the reference?")).expect(200);
        JsonNode mine = get("/api/candidates/me/eval/grievances", vikram).expect(200).json().get(0);
        assertThat(mine.get("status").asText()).isEqualTo("INFO_REQUIRED");
        assertThat(mine.toString()).doesNotContain("Asked moderator");          // internal remarks stay internal
        post("/api/candidates/me/eval/grievances/" + gr + "/reply", vikram, json("message", "Page 12 of the textbook.")).expect(200);
        assertThat(post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "RESOLVE", "text", "Marks revised", "outcome", "MARKS_REVISED"))
                .expect(409).code()).isEqualTo("NO_REVISION");
        post("/api/admin/eval/sheets/" + ref + "/revise", moderator, json("questionKey", "B-1", "marks", 4.5, "reason", "Both points present", "grievanceRef", gr)).expect(200);
        post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "RESOLVE", "text", "Re-evaluated: B-1 now 4.5", "outcome", "MARKS_REVISED")).expect(200);
        JsonNode closed = get("/api/candidates/me/eval/grievances", vikram).expect(200).json().get(0);
        assertThat(closed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(closed.get("history").findValuesAsText("action")).contains("SUBMITTED", "UNDER_REVIEW", "INFO_REQUIRED", "CANDIDATE_REPLY", "RESOLVED");
        assertThat(post("/api/admin/eval/grievances/" + gr + "/act", grievanceOfficer, json("action", "REMARK", "text", "late")).expect(409).code()).isEqualTo("CLOSED");
        assertThat(get("/api/admin/eval/reports/grievances", evaladmin).expect(200).json().at("/byOutcome/MARKS_REVISED").asInt()).isPositive();
        assertThat(count("select count(*) from notification where template_code = 'EVAL_UPDATE'")).isPositive();
    }

    @Test
    @DisplayName("team management: only system administrators manage accounts and roles; every change is audited")
    void teamAndRbac() throws Exception {
        assertThat(post("/api/admin/eval/team", evaladmin, json("username", "eval.new", "fullName", "New Evaluator", "password", "Strong@Pass123",
                "role", "EVALUATOR", "scopes", List.of("GATE-27"))).expect(403).code()).isEqualTo("FORBIDDEN");
        post("/api/admin/eval/team", admin, json("username", "eval.new", "fullName", "New Evaluator", "password", "Strong@Pass123",
                "role", "EVALUATOR", "scopes", List.of("GATE-27"))).expect(200);
        assertThat(post("/api/admin/eval/team", admin, json("username", "eval.x", "fullName", "X", "password", "Strong@Pass123",
                "role", "SUPER_ADMIN", "scopes", List.of())).expect(403).code()).isEqualTo("FORBIDDEN");
        put("/api/admin/eval/team/eval.new", admin, json("roles", List.of("EVALUATOR", "SUBJECT_EXPERT"), "scopes", List.of("*"))).expect(200);
        JsonNode team = get("/api/admin/eval/team", admin).expect(200).json();
        JsonNode m = null;
        for (JsonNode x : team.get("members")) if ("eval.new".equals(x.get("username").asText())) m = x;
        assertThat(m.get("roles").toString()).contains("SUBJECT_EXPERT");
        adminLogin("eval.new", "Strong@Pass123");
        get("/api/admin/eval/grievances", official).expect(403);
        get("/api/admin/eval/dashboard", vikram).expect(403);
        get("/api/admin/eval/dashboard", official).expect(200);
        assertThat(count("select count(*) from audit_event where action in ('EV_TEAM_CREATED', 'EV_TEAM_UPDATED')")).isGreaterThanOrEqualTo(2);
    }
}
