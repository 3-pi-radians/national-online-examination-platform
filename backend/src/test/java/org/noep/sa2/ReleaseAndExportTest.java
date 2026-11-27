package org.noep.sa2;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa2.vault.workflow.Sa3AcknowledgementHandler;
import org.noep.support.VaultTestBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA2 – key ceremonies, distribution to SA3, release and answer-key export to SA4")
class ReleaseAndExportTest extends VaultTestBase {

    @Autowired Sa3AcknowledgementHandler sa3;

    private JsonNode schedule(String admin, long v, List<Long> custodians, int k, Instant notBefore) throws Exception {
        return super.post("/api/vault/key-ceremonies", admin, json("paperVersionId", v, "custodianIds", custodians, "threshold", k,
                "releaseNotBefore", notBefore.toString(), "centres", List.of("Delhi", "Mumbai"), "shifts", List.of("S1", "S2"))).json();
    }

    @Test
    @DisplayName("k-of-n custodian release: blocked before threshold, before time and before SA3 receipt; then released and verified by SA3")
    void keyCeremonyAndRelease() throws Exception {
        long v = encryptedGatePaper(31);
        String admin = staff("examadmin.gate");
        List<Long> custodians = List.of(staffId("custodian1"), staffId("custodian2"), staffId("custodian3"));
        Instant future = Instant.now().plusSeconds(3600);

        // validation: threshold, custodian eligibility, scheduler not a custodian, time in the future
        assertThat(super.post("/api/vault/key-ceremonies", admin, json("paperVersionId", v, "custodianIds", custodians, "threshold", 1,
                "releaseNotBefore", future.toString())).expect(400).json().toString()).contains("threshold");
        assertThat(super.post("/api/vault/key-ceremonies", admin, json("paperVersionId", v, "custodianIds", List.of(staffId("custodian1"), staffId("setter.cs")),
                "threshold", 2, "releaseNotBefore", future.toString())).expect(400).json().toString()).contains("not an approved key custodian");
        assertThat(super.post("/api/vault/key-ceremonies", admin, json("paperVersionId", v, "custodianIds", custodians, "threshold", 2,
                "releaseNotBefore", Instant.now().minusSeconds(10).toString())).expect(400).json().toString()).contains("future");

        JsonNode c = schedule(admin, v, custodians, 2, future);
        long cid = c.get("id").asLong();
        assertThat(c.get("status").asText()).isEqualTo("AWAITING_APPROVALS");
        assertThat(c.get("bundles").size()).isEqualTo(4); // 2 centres × 2 shifts
        assertThat(c.get("bundles").findValuesAsText("setLabel")).contains("A", "B");
        // the release key itself is never stored – only n wrapped Shamir shares
        assertThat(jdbc.queryForObject("select count(*) from pv_key_share where ceremony_id = ?", Integer.class, cid)).isEqualTo(3);

        // release blocked: threshold not met (and every attempt is recorded)
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(409).code()).isEqualTo("THRESHOLD_NOT_MET");
        String c1 = staff("custodian1");
        super.post("/api/vault/key-ceremonies/" + cid + "/approvals", c1, json("decision", "APPROVE")).expect(200);
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/approvals", c1, json("decision", "APPROVE")).expect(409).code()).isEqualTo("DUPLICATE_DECISION");
        // a key custodian of another ceremony or a non-custodian cannot approve
        String outsider = approvedStaff(uniqueEmail("cust"), List.of("KEY_CUSTODIAN"), List.of(), List.of("GATE"), List.of("English"));
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/approvals", outsider, json("decision", "APPROVE")).expect(403).code()).isEqualTo("NOT_A_CUSTODIAN");
        super.post("/api/vault/key-ceremonies/" + cid + "/approvals", staff("custodian3"), json("decision", "APPROVE")).expect(200);
        assertThat(get("/api/vault/key-ceremonies/" + cid, admin).expect(200).text("status")).isEqualTo("THRESHOLD_MET");

        // release blocked: too early
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(409).code()).isEqualTo("RELEASE_TOO_EARLY");
        jdbc.update("update pv_key_ceremony set release_not_before = ? where id = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(5)), cid);
        // release blocked: SA3 has not received the bundles yet
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(409).code()).isEqualTo("BUNDLES_NOT_ACKNOWLEDGED");
        JsonNode dispatched = super.post("/api/vault/key-ceremonies/" + cid + "/dispatch", admin, null).expect(200).json();
        assertThat(dispatched.get("bundles").findValuesAsText("status")).containsOnly("ACKNOWLEDGED");
        // a key custodian cannot trigger the release
        super.post("/api/vault/key-ceremonies/" + cid + "/release", c1, null).expect(403);

        JsonNode released = super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(200).json();
        assertThat(released.get("status").asText()).isEqualTo("RELEASED");
        assertThat(released.get("paperStatus").asText()).isEqualTo("RELEASED");
        assertThat(released.get("bundles").findValuesAsText("status")).containsOnly("KEY_RELEASED");
        assertThat(released.get("attempts").findValuesAsText("outcome")).containsExactly("BLOCKED", "BLOCKED", "BLOCKED", "RELEASED");
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(409).code()).isEqualTo("ALREADY_RELEASED");
        assertThat(jdbc.queryForObject("select count(*) from audit_event where action = 'KEY_RELEASE_BLOCKED'", Integer.class)).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("answer keys: sealed until the exam is over, exported once per revision, revisions after challenges")
    void answerKeyExport() throws Exception {
        long v = encryptedGatePaper(41);
        String admin = staff("examadmin.gate");
        long cid = schedule(admin, v, List.of(staffId("custodian1"), staffId("custodian2"), staffId("custodian3")), 2,
                Instant.now().plusSeconds(3600)).get("id").asLong();
        super.post("/api/vault/key-ceremonies/" + cid + "/approvals", staff("custodian1"), json("decision", "APPROVE")).expect(200);
        super.post("/api/vault/key-ceremonies/" + cid + "/approvals", staff("custodian2"), json("decision", "APPROVE")).expect(200);
        super.post("/api/vault/key-ceremonies/" + cid + "/dispatch", admin, null).expect(200);
        jdbc.update("update pv_key_ceremony set release_not_before = ? where id = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(5)), cid);
        super.post("/api/vault/key-ceremonies/" + cid + "/release", admin, null).expect(200);

        // released, but the GATE shifts (2027) have not ended
        assertThat(super.post("/api/vault/paper-versions/" + v + "/answer-key-exports", admin, null).expect(403).code()).isEqualTo("EXAM_NOT_OVER");
        // simulate the end of the examination
        jdbc.update("update pv_distribution_bundle set shift_starts_at = ? where ceremony_id = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(86400)), cid);
        get("/api/vault/paper-versions/" + v + "/answer-key?set=A", staff("reviewer")).expect(403);
        JsonNode key = get("/api/vault/paper-versions/" + v + "/answer-key?set=A", admin).expect(200).json();
        assertThat(key.get("document").asText()).isEqualTo("ANSWER_KEY");

        JsonNode export = super.post("/api/vault/paper-versions/" + v + "/answer-key-exports", admin, null).expect(200).json();
        assertThat(export.get("status").asText()).isEqualTo("ACKNOWLEDGED"); // mock SA4 decrypted and parsed it
        assertThat(export.get("revisionNo").asInt()).isEqualTo(1);
        assertThat(super.post("/api/vault/paper-versions/" + v + "/answer-key-exports", admin, null).expect(409).code()).isEqualTo("ALREADY_EXPORTED");

        // revised key after a challenge → new revision → exported again
        int q = key.at("/sections/0/answers/0/q").asInt();
        JsonNode rev = super.post("/api/vault/paper-versions/" + v + "/answer-key/A/revisions", admin, json("changes",
                List.of(json("q", q, "sectionCode", "A", "key", json("correct", "D"), "reason", "Challenge CH-17 upheld")))).expect(200).json();
        assertThat(rev.get("revisionNo").asInt()).isEqualTo(2);
        JsonNode revised = get("/api/vault/paper-versions/" + v + "/answer-key?set=A", admin).expect(200).json();
        assertThat(revised.at("/sections/0/answers/0/revised").asBoolean()).isTrue();
        assertThat(super.post("/api/vault/paper-versions/" + v + "/answer-key-exports", admin, null).expect(200).json().get("revisionNo").asInt()).isEqualTo(2);
        assertThat(get("/api/vault/paper-versions/" + v + "/answer-key-exports", admin).expect(200).json().size()).isEqualTo(2);
    }

    @Test
    @DisplayName("SA3 acknowledgements must be signed; cancelling a ceremony destroys the key shares")
    void sa3SignedAcksAndCancel() throws Exception {
        long v = encryptedGatePaper(51);
        String admin = staff("examadmin.gate");
        JsonNode c = schedule(admin, v, List.of(staffId("custodian1"), staffId("custodian2")), 2, Instant.now().plusSeconds(3600));
        long cid = c.get("id").asLong();
        String bundleRef = c.at("/bundles/0/bundleRef").asText();
        String body = "{\"bundleRef\":\"" + bundleRef + "\",\"integrityVerified\":true,\"receiverRef\":\"SA3-T1\"}";
        int forged = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/vault/integration/sa3/acknowledgements").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-SA3-Signature", "00ff")).andReturn().getResponse().getStatus();
        assertThat(forged).isEqualTo(401);
        String ok = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/vault/integration/sa3/acknowledgements").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-SA3-Signature", sa3.sign(body))).andReturn().getResponse().getContentAsString();
        assertThat(ok).contains("ACKNOWLEDGED");

        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/cancel", admin, json("reason", "")).expect(400).code()).isEqualTo("REASON_REQUIRED");
        JsonNode cancelled = super.post("/api/vault/key-ceremonies/" + cid + "/cancel", admin, json("reason", "Centre list changed")).expect(200).json();
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("paperStatus").asText()).isEqualTo("ENCRYPTED");
        assertThat(jdbc.queryForObject("select count(*) from pv_key_share where ceremony_id = ?", Integer.class, cid)).isZero();
        assertThat(super.post("/api/vault/key-ceremonies/" + cid + "/approvals", staff("custodian1"), json("decision", "APPROVE")).expect(409).code())
                .isEqualTo("CEREMONY_CLOSED");
    }
}
