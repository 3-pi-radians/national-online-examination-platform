package org.noep.sa3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa1.allocation.AdmitCardRepository;
import org.noep.sa1.allocation.AdmitCardService;
import org.noep.sa2.vault.workflow.ReleaseService;
import org.noep.sa3.delivery.api.PaperIntakeApi;

import org.noep.sa3.delivery.cloud.NationalStore;
import org.noep.sa3.delivery.edge.EdgeSyncService;
import org.noep.sa3.delivery.edge.SubmissionService;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.noep.seed.CbtDrillService;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA3 – CBT delivery: check-in, paper release, autosave, offline sync, submission, SA4 handoff")
class CbtDeliveryTest extends ApiTestBase {

    @Autowired CbtDrillService drills;
    @Autowired ReleaseService releases;
    @Autowired AdmitCardService admitCards;
    @Autowired AdmitCardRepository cards;
    @Autowired EdgeSyncService sync;
    @Autowired SubmissionService submissions;
    @Autowired NationalStore national;
    @Autowired org.noep.sa3.delivery.cloud.Sa4EvaluationAdapter sa4;
    @Autowired PaperIntakeApi intake;

    static final String ANANYA = "ananya.iyer@noep.test", VIKRAM = "vikram.rao@noep.test";
    String invigilator, admin;

    @BeforeEach
    void setUp() throws Exception {
        invigilator = adminLogin("invigilator", "Invig@12345");
        admin = adminLogin("admin", "Admin@12345");
        sa4.simulateOutage(false);
    }

    @AfterEach
    void links() {
        jdbc.update("update cbt_edge_node set cloud_link_up = true");
    }

    // ------------------------------------------------------------------ fixture

    record Drill(String exam, long examId, String ceremony) {}

    /** A drill exam whose shift starts in {@code startsIn}; when {@code release} the key is released once it starts. */
    Drill drill(Duration startsIn, boolean release) throws Exception {
        Instant start = Instant.now().plus(startsIn);
        Map<String, Object> d = drills.createAt(start, 20, start.minusMillis(800));
        Drill r = new Drill((String) d.get("examCode"), ((Number) d.get("examId")).longValue(), (String) d.get("ceremonyRef"));
        if (release) {
            long wait = Duration.between(Instant.now(), start).toMillis() + 150;
            if (wait > 0) Thread.sleep(wait);
            assertThat(releases.releaseDue()).isPositive();
        }
        return r;
    }

    String cardNo(String exam, String email) {
        return jdbc.queryForObject("select k.card_no from admit_card k join centre_allocation a on a.id = k.allocation_id "
                + "join examination e on e.id = a.exam_id join candidate_profile c on c.id = a.candidate_id "
                + "where e.code = ? and c.email = ? and k.status = 'VALID'", String.class, exam, email);
    }

    String centreOf(String exam, String email) {
        return jdbc.queryForObject("select ce.centre_code from centre_allocation a join exam_centre ce on ce.id = a.centre_id "
                + "join examination e on e.id = a.exam_id join candidate_profile c on c.id = a.candidate_id "
                + "where e.code = ? and c.email = ? and a.status = 'ACTIVE'", String.class, exam, email);
    }

    String qrToken(String cardNo) {
        return admitCards.token(cards.findByCardNo(cardNo).orElseThrow());
    }

    String checkIn(String exam, String email) throws Exception {
        String card = cardNo(exam, email);
        return post("/api/admin/cbt/checkin", invigilator, json("admitCard", qrToken(card), "centreCode", centreOf(exam, email),
                "identityMethod", "BIOMETRIC_MOCK", "identityConfirmed", true)).expect(200).text("sessionRef");
    }

    ObjectNode event(String id, long seq, String q, Object answer) {
        ObjectNode e = mapper.createObjectNode();
        e.put("eventId", id);
        e.put("seq", seq);
        e.put("questionKey", q);
        e.set("answer", mapper.valueToTree(answer));
        e.put("marked", false);
        e.put("clientTime", Instant.now().toString());
        return e;
    }

    Response send(String token, String ref, ObjectNode... events) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        ArrayNode arr = body.putArray("events");
        for (ObjectNode e : events) arr.add(e);
        return post("/api/candidates/me/cbt/sessions/" + ref + "/events", token, body);
    }

    static String id() {
        return UUID.randomUUID().toString();
    }

    /** Question keys of the paper in order, e.g. A-1, A-2, B-1 … */
    List<String> questionKeys(JsonNode session) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (JsonNode sec : session.at("/paper/sections")) for (JsonNode q : sec.get("questions")) out.add(sec.get("code").asText() + "-" + q.get("q").asInt());
        return out;
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("check-in validates the QR admit card, centre, identity and window; duplicates are refused; a session is created")
    void checkIn() throws Exception {
        Drill d = drill(Duration.ofMinutes(30), false);
        String card = cardNo(d.exam(), ANANYA), centre = centreOf(d.exam(), ANANYA);
        String other = centre.equals("DEL-001") ? "DEL-002" : "DEL-001";

        // forged QR and unknown card number
        assertThat(post("/api/admin/cbt/checkin/lookup", invigilator, json("admitCard", "T-FAKE.0000", "centreCode", centre)).expect(422).code())
                .isEqualTo("ADMIT_CARD_INVALID");
        assertThat(post("/api/admin/cbt/checkin/lookup", invigilator, json("admitCard", "ADM-NOPE", "centreCode", centre)).expect(422).code())
                .isEqualTo("ADMIT_CARD_INVALID");
        // genuine card, scanned as a full verification URL
        JsonNode look = post("/api/admin/cbt/checkin/lookup", invigilator,
                json("admitCard", "http://localhost/verify-admit-card?token=" + qrToken(card), "centreCode", centre)).expect(200).json();
        assertThat(look.get("verdict").asText()).isEqualTo("OK");
        assertThat(look.at("/seat/candidateName").asText()).isEqualTo("Ananya Iyer");
        // wrong centre, identity not confirmed, photo ID without reference
        assertThat(post("/api/admin/cbt/checkin", invigilator, json("admitCard", card, "centreCode", other, "identityMethod", "BIOMETRIC_MOCK",
                "identityConfirmed", true)).expect(409).code()).isEqualTo("WRONG_CENTRE");
        assertThat(post("/api/admin/cbt/checkin", invigilator, json("admitCard", card, "centreCode", centre, "identityMethod", "BIOMETRIC_MOCK",
                "identityConfirmed", false)).expect(422).code()).isEqualTo("IDENTITY_NOT_CONFIRMED");
        assertThat(post("/api/admin/cbt/checkin", invigilator, json("admitCard", card, "centreCode", centre, "identityMethod", "PHOTO_ID_VISUAL",
                "identityConfirmed", true)).expect(400).code()).isEqualTo("ID_REFERENCE_REQUIRED");

        // success by card number + photo ID; then a duplicate is refused
        JsonNode ok = post("/api/admin/cbt/checkin", invigilator, json("admitCard", card, "centreCode", centre, "identityMethod", "PHOTO_ID_VISUAL",
                "identityConfirmed", true, "idLast4", "0101")).expect(200).json();
        assertThat(ok.get("late").asBoolean()).isFalse();
        assertThat(post("/api/admin/cbt/checkin", invigilator, json("admitCard", qrToken(card), "centreCode", centre,
                "identityMethod", "BIOMETRIC_MOCK", "identityConfirmed", true)).expect(409).code()).isEqualTo("ALREADY_CHECKED_IN");

        // the candidate sees the session; it cannot start before the release
        String token = login(ANANYA, "Demo@12345");
        JsonNode exams = get("/api/candidates/me/cbt/exams", token).expect(200).json();
        JsonNode mine = null;
        for (JsonNode e : exams) if (e.get("examCode").asText().equals(d.exam())) mine = e;
        assertThat(mine.get("stage").asText()).isEqualTo("NOT_STARTED");
        String ref = ok.get("sessionRef").asText();
        assertThat(mine.get("sessionRef").asText()).isEqualTo(ref);
        JsonNode s = get("/api/candidates/me/cbt/sessions/" + ref, token).expect(200).json();
        assertThat(s.get("paperAvailable").asBoolean()).isFalse();
        assertThat(s.path("paper").isMissingNode() || s.path("paper").isNull()).isTrue();
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(409).code()).isEqualTo("PAPER_NOT_RELEASED");
        // another candidate cannot open it
        get("/api/candidates/me/cbt/sessions/" + ref, login(VIKRAM, "Demo@12345")).expect(404);
        // an invigilator of another centre cannot check in here
        jdbc.update("delete from cbt_invigilator_centre where username = 'invigilator' and centre_code = ?", other);
        assertThat(post("/api/admin/cbt/checkin/lookup", invigilator, json("admitCard", card, "centreCode", other)).expect(403).code()).isEqualTo("FORBIDDEN");
        jdbc.update("insert into cbt_invigilator_centre (username, centre_code) values ('invigilator', ?)", other);
        assertThat(count("select count(*) from audit_event where action = 'CBT_CHECKED_IN' and entity_id = ?", ref)).isEqualTo(1);
    }

    @Test
    @DisplayName("bundles are verified on receipt; a tampered bundle or a wrong key is rejected; the paper opens only after the shift starts")
    void paperRelease() throws Exception {
        PaperIntakeApi.BundleReceipt bad = intake.receiveBundle(new PaperIntakeApi.Bundle("BDL-TAMPERED1", "KC-X", "X-27", "P-1", 1, "A", "Delhi", "S1",
                Instant.now(), Instant.now(), new byte[12], new byte[]{1, 2, 3}, "00", "aad", "{}"));
        assertThat(bad.integrityVerified()).isFalse();

        Drill d = drill(Duration.ofSeconds(4), false);
        assertThat(count("select count(*) from cbt_paper_bundle where exam_code = ? and status = 'RECEIVED'", d.exam())).isEqualTo(1);
        String bundle = jdbc.queryForObject("select bundle_ref from cbt_paper_bundle where exam_code = ?", String.class, d.exam());
        PaperIntakeApi.KeyReceipt wrong = intake.receiveReleaseKey(new PaperIntakeApi.ReleaseKey(d.ceremony(), new byte[32],
                EdgeCrypto.sha256(new byte[32]), List.of(bundle), Instant.now()));
        assertThat(wrong.accepted()).isFalse();
        String ref = checkIn(d.exam(), ANANYA);
        String token = login(ANANYA, "Demo@12345");
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(409).code()).isEqualTo("PAPER_NOT_RELEASED");

        Thread.sleep(4300);
        assertThat(releases.releaseDue()).isPositive();
        assertThat(count("select count(*) from cbt_paper_bundle where exam_code = ? and status = 'KEY_HELD'", d.exam())).isEqualTo(1);
        JsonNode s = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        assertThat(s.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(questionKeys(s)).hasSize(9);
        assertThat(s.toString()).doesNotContain("\"correct\"").doesNotContain("modelAnswer").doesNotContain("acceptedAnswers");
    }

    @Test
    @DisplayName("answers autosave with ids and sequences; duplicates and out-of-order events never overwrite newer answers; restart recovers them")
    void autosaveOrderingAndRecovery() throws Exception {
        Drill d = drill(Duration.ofSeconds(3), true);
        String ref = checkIn(d.exam(), VIKRAM);
        String token = login(VIKRAM, "Demo@12345");
        JsonNode s = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        List<String> q = questionKeys(s);

        String e1 = id();
        JsonNode r = send(token, ref, event(e1, 1, q.get(0), "A"), event(id(), 2, q.get(1), "C")).expect(200).json();
        assertThat(r.get("acked")).hasSize(2);
        assertThat(r.get("lastSeq").asLong()).isEqualTo(2);
        // the same event again (retry after a lost response) is acknowledged without effect
        send(token, ref, event(e1, 1, q.get(0), "A")).expect(200);
        assertThat(count("select count(*) from cbt_answer_event where event_id = ?", e1)).isEqualTo(1);
        // newer answer seq 5, then a delayed older one seq 4 for the same question
        send(token, ref, event(id(), 5, q.get(0), "D")).expect(200);
        JsonNode late = send(token, ref, event(id(), 4, q.get(0), "B")).expect(200).json();
        assertThat(late.get("stale")).hasSize(1);
        // a sequence number reused by a different event, or an unknown question, is refused
        assertThat(send(token, ref, event(id(), 5, q.get(2), "X")).expect(409).code()).isEqualTo("SEQ_CONFLICT");
        assertThat(send(token, ref, event(id(), 6, "Z-9", "X")).expect(400).code()).isEqualTo("UNKNOWN_QUESTION");

        // "browser restart": a fresh open returns the stored answers and the last sequence
        JsonNode again = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        assertThat(again.get("lastSeq").asLong()).isEqualTo(5);
        Map<String, String> saved = new java.util.HashMap<>();
        again.get("answers").forEach(a -> saved.put(a.get("questionKey").asText(), a.get("answer").asText()));
        assertThat(saved).containsEntry(q.get(0), "D").containsEntry(q.get(1), "C");
        // answers are encrypted at rest on the edge server
        assertThat(jdbc.queryForList("select answer_enc from cbt_answer", String.class)).noneMatch(x -> x != null && x.contains("\"D\""));
    }

    @Test
    @DisplayName("critical flow: internet outage, terminal restart, recovery, submission, then synchronisation and SA4 handoff – nothing lost")
    void criticalOfflineFlow() throws Exception {
        Drill d = drill(Duration.ofSeconds(3), true);
        String ref = checkIn(d.exam(), ANANYA);
        String centre = centreOf(d.exam(), ANANYA);
        String token = login(ANANYA, "Demo@12345");
        JsonNode s = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        List<String> q = questionKeys(s);

        send(token, ref, event(id(), 1, q.get(0), "A"), event(id(), 2, q.get(1), "B")).expect(200);
        sync.syncAll();
        assertThat(count("select count(*) from cbt_cloud_answer_event where session_ref = ?", ref)).isEqualTo(2);

        // internet goes down at the centre (development control); answering continues at the edge
        post("/api/admin/cbt/centres/" + centre + "/link", invigilator, json("up", false)).expect(200);
        JsonNode r = send(token, ref, event(id(), 3, q.get(2), List.of("A", "C")), event(id(), 4, q.get(3), 15)).expect(200).json();
        assertThat(r.get("lastSeq").asLong()).isEqualTo(4);
        assertThat(sync.syncAll().blockedCentres()).contains(centre);
        assertThat(r.get("cloudSyncedThrough").asLong()).isEqualTo(2);

        // terminal restart: session recovered with every answer
        JsonNode rec = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        assertThat(rec.get("answers")).hasSize(4);
        send(token, ref, event(id(), 5, q.get(4), "seven")).expect(200);

        // the invigilator dashboard shows the outage and pending items, without any answers
        JsonNode dash = get("/api/admin/cbt/centres/" + centre + "/dashboard?exam=" + d.exam(), invigilator).expect(200).json();
        assertThat(dash.get("cloudLinkUp").asBoolean()).isFalse();
        assertThat(dash.get("pendingEvents").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(dash.toString()).doesNotContain("seven");

        // submission is final at the edge while the link is down: cloud status stays PENDING
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/submit", token, json("lastSeq", 6)).expect(409).code()).isEqualTo("PENDING_ANSWERS");
        JsonNode receipt = post("/api/candidates/me/cbt/sessions/" + ref + "/submit", token, json("lastSeq", 5)).expect(200).json();
        assertThat(receipt.get("finalSeq").asLong()).isEqualTo(5);
        assertThat(receipt.get("answered").asInt()).isEqualTo(5);
        assertThat(get("/api/candidates/me/cbt/sessions/" + ref + "/receipt", token).expect(200).text("cloudStatus")).isEqualTo("PENDING");
        assertThat(count("select count(*) from cbt_cloud_submission where session_ref = ?", ref)).isZero();
        // answers are locked after submission; a repeated submit returns the same receipt
        assertThat(send(token, ref, event(id(), 6, q.get(5), "late")).expect(409).code()).isEqualTo("SESSION_SUBMITTED");
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/submit", token, json("lastSeq", 5)).expect(200).text("snapshotHash"))
                .isEqualTo(receipt.get("snapshotHash").asText());

        // internet returns: pending events, then the submission, reach the national server and SA4
        post("/api/admin/cbt/centres/" + centre + "/link", invigilator, json("up", true)).expect(200);
        assertThat(count("select count(*) from cbt_cloud_answer_event where session_ref = ?", ref)).isEqualTo(5);
        assertThat(get("/api/candidates/me/cbt/sessions/" + ref + "/receipt", token).expect(200).text("cloudStatus")).isEqualTo("SYNCED");
        assertThat(jdbc.queryForObject("select sa4_status from cbt_cloud_submission where session_ref = ?", String.class, ref)).isEqualTo("DELIVERED");
        assertThat(count("select count(*) from ev_answer_sheet where session_ref = ?", ref)).isEqualTo(1);

        // the snapshot is immutable and self-verifying
        String snap = jdbc.queryForObject("select snapshot_json from cbt_snapshot s join cbt_session x on x.id = s.session_id where x.session_ref = ?",
                String.class, ref);
        assertThat(EdgeCrypto.sha256(snap)).isEqualTo(receipt.get("snapshotHash").asText());
        JsonNode sj = mapper.readTree(snap);
        assertThat(sj.get("finalSeq").asLong()).isEqualTo(5);
        assertThat(sj.get("candidateNeid").asText()).startsWith("N");
        assertThat(sj.get("answers")).hasSize(9);
        assertThat(sj.get("answers").get(2).get("answer").toString()).isEqualTo("[\"A\",\"C\"]");
    }

    @Test
    @DisplayName("the timer is authoritative: early time-up is refused, expired sessions are auto-submitted, SA4 outages are retried")
    void timerAutoSubmitAndSa4Retry() throws Exception {
        Drill d = drill(Duration.ofSeconds(3), true);
        String ref = checkIn(d.exam(), VIKRAM);
        String token = login(VIKRAM, "Demo@12345");
        JsonNode s = post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200).json();
        send(token, ref, event(id(), 1, questionKeys(s).get(0), "B")).expect(200);
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/time-up", token, null).expect(409).code()).isEqualTo("TIME_REMAINING");

        // extra time moves the deadline
        Instant before = Instant.parse(s.get("endsAt").asText());
        post("/api/admin/cbt/sessions/" + ref + "/extra-time", admin, json("minutes", 10, "reason", "PwD compensatory time")).expect(200);
        JsonNode hb = post("/api/candidates/me/cbt/sessions/" + ref + "/heartbeat", token, null).expect(200).json();
        assertThat(Instant.parse(hb.get("endsAt").asText())).isEqualTo(before.plus(Duration.ofMinutes(10)));

        // the deadline passes (simulated by moving it into the past) → automatic submission
        sa4.simulateOutage(true);
        jdbc.update("update cbt_session set ends_at = ? where session_ref = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(120)), ref);
        submissions.autoSubmitDue();
        JsonNode rc = get("/api/candidates/me/cbt/sessions/" + ref + "/receipt", token).expect(200).json();
        assertThat(rc.get("mode").asText()).isEqualTo("AUTO");
        assertThat(rc.get("answered").asInt()).isEqualTo(1);
        sync.syncAll();
        assertThat(jdbc.queryForObject("select sa4_status from cbt_cloud_submission where session_ref = ?", String.class, ref)).isEqualTo("PENDING");
        sa4.simulateOutage(false);
        national.retrySa4();
        assertThat(jdbc.queryForObject("select sa4_status from cbt_cloud_submission where session_ref = ?", String.class, ref)).isEqualTo("DELIVERED");
    }

    @Test
    @DisplayName("proctoring records warnings only; invigilators report incidents; administrators see delivery and sync reports")
    void proctoringAndReports() throws Exception {
        Drill d = drill(Duration.ofSeconds(3), true);
        String ref = checkIn(d.exam(), ANANYA);
        String centre = centreOf(d.exam(), ANANYA);
        String token = login(ANANYA, "Demo@12345");
        post("/api/candidates/me/cbt/sessions/" + ref + "/start", token, null).expect(200);
        post("/api/candidates/me/cbt/sessions/" + ref + "/activity", token, json("type", "TAB_HIDDEN", "description", "Left the exam tab")).expect(200);
        post("/api/candidates/me/cbt/sessions/" + ref + "/activity", token, json("type", "FULLSCREEN_EXIT")).expect(200);
        assertThat(post("/api/candidates/me/cbt/sessions/" + ref + "/activity", token, json("type", "FACE_MISSING")).expect(400).code())
                .isEqualTo("UNKNOWN_EVENT");
        post("/api/admin/cbt/incidents", invigilator, json("centreCode", centre, "sessionRef", ref, "kind", "INCIDENT",
                "description", "Candidate talking to neighbour")).expect(200);
        JsonNode tech = post("/api/admin/cbt/incidents", invigilator, json("centreCode", centre, "kind", "TECHNICAL",
                "description", "Terminal 12 frozen")).expect(200).json();
        post("/api/admin/cbt/incidents/" + tech.get("id").asLong() + "/resolve", invigilator, json("resolution", "Moved to spare terminal")).expect(200);

        JsonNode dash = get("/api/admin/cbt/centres/" + centre + "/dashboard?exam=" + d.exam(), invigilator).expect(200).json();
        assertThat(dash.get("warnings").findValuesAsText("type")).contains("TAB_HIDDEN", "FULLSCREEN_EXIT", "INVIGILATOR_REPORT");
        JsonNode row = null;
        for (JsonNode x : dash.get("candidates")) if (ref.equals(x.path("sessionRef").asText())) row = x;
        assertThat(row.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(row.get("warnings").asInt()).isEqualTo(3);
        assertThat(row.get("remainingSeconds").asLong()).isPositive();
        assertThat(dash.get("incidents").findValuesAsText("status")).contains("OPEN", "RESOLVED");
        // the session continues: warnings never block or disqualify
        assertThat(count("select count(*) from cbt_session where session_ref = ? and status = 'IN_PROGRESS'", ref)).isEqualTo(1);

        // invigilators cannot use administrator screens; administrators see the overview
        get("/api/admin/cbt/overview", invigilator).expect(403);
        JsonNode ov = get("/api/admin/cbt/overview", admin).expect(200).json();
        assertThat(ov.get("bundles").findValuesAsText("examCode")).contains(d.exam());
        put("/api/admin/cbt/exams/" + d.exam() + "/rules", admin, json("reportingOpensMinutes", 60, "lateEntryMinutes", 0, "proctoringEnabled", false)).expect(200);
        post("/api/candidates/me/cbt/sessions/" + ref + "/activity", token, json("type", "TAB_HIDDEN")).expect(200);
        assertThat(count("select count(*) from cbt_proctor_event p join cbt_session s on s.id = p.session_id where s.session_ref = ?", ref)).isEqualTo(3);
        // late entry is now closed for this drill
        assertThat(post("/api/admin/cbt/checkin", invigilator, json("admitCard", cardNo(d.exam(), VIKRAM), "centreCode", centreOf(d.exam(), VIKRAM),
                "identityMethod", "BIOMETRIC_MOCK", "identityConfirmed", true)).expect(409).code()).isEqualTo("LATE_ENTRY_CLOSED");
    }
}
