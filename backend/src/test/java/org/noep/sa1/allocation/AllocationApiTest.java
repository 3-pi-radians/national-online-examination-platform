package org.noep.sa1.allocation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA1-M3: centres, allocation runs, manual changes and admit cards")
class AllocationApiTest extends ApiTestBase {

    @Autowired AdmitCardService admitCards;
    @Autowired AdmitCardRepository cardRepo;

    String admin, examAdmin;
    long gate;
    int shifts;
    static int seq = 0;

    @BeforeEach
    void setUp() throws Exception {
        admin = adminLogin("admin", "Admin@12345");
        examAdmin = adminLogin("examadmin", "Exam@12345");
        gate = examId("GATE-27");
        shifts = count("select count(*) from exam_shift where exam_id = ? and active = true and starts_at is not null", gate);
        assertThat(shifts).isPositive();
    }

    // ------------------------------------------------------------ helpers

    /** Each test uses its own city (none of these has a seeded centre), because the context is shared within the class. */
    long centreIn(String city, int seats) throws Exception {
        String code = city.substring(0, 3).toUpperCase() + "-" + (100 + seq++);
        JsonNode c = post("/api/admin/centres", examAdmin, centreBody(code, city, seats)).expect(201).json();
        post("/api/admin/centres/" + c.get("id").asLong() + "/approve", admin, json("remarks", "ok")).expect(200);
        return c.get("id").asLong();
    }

    Object centreBody(String code, String city, int seats) {
        return json("centreCode", code, "name", "Test centre " + code, "address", "Main road", "city", city, "state", "Bihar",
                "pinCode", "800001", "contactPerson", "Superintendent", "contactPhone", "9876500000", "contactEmail", "c@x.test",
                "labs", List.of(java.util.Map.of("labCode", "LAB-A", "seats", seats, "active", true)));
    }

    /** A synthetic candidate with a submitted GATE-27 application preferring the given cities. */
    long application(String... cities) {
        int n = ++seq;
        Instant at = Instant.parse("2026-11-01T00:00:00Z").plusSeconds(n);
        jdbc.update("insert into candidate_profile (neid, full_name, date_of_birth, gender, category, pwd, email, mobile, identity_hash, "
                        + "masked_identity_ref, identity_verified, profile_source, status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "NT" + (100000 + n), "Test Candidate " + n, java.sql.Date.valueOf("2002-01-01"), "M", "GEN", false, "alloc" + n + "@x.test",
                "70000" + String.format("%05d", n), "hash-alloc-" + n, "XXXX-XXXX-" + n, true, "SEED", "ACTIVE", Timestamp.from(at), Timestamp.from(at));
        long cand = jdbc.queryForObject("select id from candidate_profile where email = ?", Long.class, "alloc" + n + "@x.test");
        return applicationFor(cand, at, cities);
    }

    long applicationFor(long candidateId, Instant at, String... cities) {
        jdbc.update("insert into exam_application (application_number, dedupe_key, candidate_id, exam_id, status, eligibility_status, "
                        + "preferences_saved, payment_status, created_at, updated_at, submitted_at) values (?,?,?,?,?,?,?,?,?,?,?)",
                "APP-T-" + candidateId + "-" + seq, candidateId + ":" + gate + ":" + seq, candidateId, gate, "SUBMITTED", "ELIGIBLE", true, "PAID",
                Timestamp.from(at), Timestamp.from(at), Timestamp.from(at));
        long app = jdbc.queryForObject("select max(id) from exam_application where candidate_id = ?", Long.class, candidateId);
        int rank = 1;
        for (String city : cities) {
            Long cityId = jdbc.queryForObject("select id from exam_city where exam_id = ? and lower(city_name) = lower(?)", Long.class, gate, city);
            jdbc.update("insert into city_preference (application_id, exam_city_id, priority) values (?,?,?)", app, cityId, rank++);
        }
        return app;
    }

    JsonNode preview(boolean fallback) throws Exception {
        return post("/api/admin/allocations/exams/" + gate + "/preview", examAdmin, json("useFallback", fallback)).expect(200).json();
    }

    JsonNode line(JsonNode run, long app) {
        for (JsonNode l : run.get("lines")) if (l.get("applicationId").asLong() == app) return l;
        throw new AssertionError("no line for application " + app);
    }

    int active(long app) {
        return count("select count(*) from centre_allocation where application_id = ? and status = 'ACTIVE'", app);
    }

    String tokenFor(long app) {
        return admitCards.token(cardRepo.findByActiveKey(String.valueOf(app)).orElseThrow());
    }

    // ------------------------------------------------------------ tests

    @Test
    @DisplayName("centre lifecycle: pending centres are not used, transitions and permissions are enforced")
    void centreLifecycle() throws Exception {
        JsonNode c = post("/api/admin/centres", examAdmin, centreBody("ROO-LC1", "Roorkee", 10)).expect(201).json();
        long id = c.get("id").asLong();
        assertThat(c.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(c.get("capacityPerShift").asInt()).isEqualTo(10);
        assertThat(post("/api/admin/centres", examAdmin, centreBody("ROO-LC1", "Roorkee", 10)).expect(409).code()).isEqualTo("CENTRE_CODE_EXISTS");

        long app = application("Roorkee");
        assertThat(line(preview(false), app).get("outcome").asText()).as("pending centre is not used").isEqualTo("PENDING");

        post("/api/admin/centres/" + id + "/approve", examAdmin, null).expect(403);                 // exam admin cannot approve
        String reviewer = adminLogin("reviewer", "Review@12345");
        post("/api/admin/centres", reviewer, centreBody("ROO-LC2", "Roorkee", 5)).expect(403);
        assertThat(post("/api/admin/centres/" + id + "/suspend", admin, json("remarks", "x")).expect(409).code()).isEqualTo("INVALID_TRANSITION");
        assertThat(post("/api/admin/centres/" + id + "/reject", admin, null).expect(400).code()).isEqualTo("REASON_REQUIRED");
        post("/api/admin/centres/" + id + "/approve", admin, json("remarks", "inspected")).expect(200);
        assertThat(line(preview(false), app).get("city").asText()).isEqualTo("Roorkee");

        post("/api/admin/centres/" + id + "/suspend", admin, json("remarks", "power outage")).expect(200);
        assertThat(line(preview(false), app).get("outcome").asText()).as("suspended centre is not used").isEqualTo("PENDING");
        post("/api/admin/centres/" + id + "/activate", admin, null).expect(200);
        assertThat(count("select count(*) from audit_event where entity_id = 'ROO-LC1'")).isGreaterThanOrEqualTo(4);
    }

    @Test
    @DisplayName("preview reserves nothing; confirm allocates, issues admit cards, queues the rest and is idempotent")
    void previewConfirm() throws Exception {
        long centre = centreIn("Guwahati", 2);
        List<Long> apps = new ArrayList<>();
        for (int i = 0; i < 2 * shifts + 1; i++) apps.add(application("Guwahati"));
        JsonNode run = preview(false);
        assertThat(count("select count(*) from centre_allocation where centre_id = ?", centre)).isZero();
        long overflow = apps.get(apps.size() - 1);
        assertThat(line(run, overflow).get("outcome").asText()).isEqualTo("PENDING");

        String ref = run.get("runRef").asText();
        JsonNode done = post("/api/admin/allocations/runs/" + ref + "/confirm", examAdmin, null).expect(200).json();
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(count("select count(*) from centre_allocation where centre_id = ? and status = 'ACTIVE'", centre)).isEqualTo(2 * shifts);
        apps.subList(0, apps.size() - 1).forEach(a -> assertThat(count("select count(*) from admit_card where application_id = ? and status = 'VALID'", a)).isEqualTo(1));
        assertThat(count("select count(*) from allocation_pending where application_id = ? and status = 'OPEN'", overflow)).isEqualTo(1);
        assertThat(count("select count(*) from notification where template_code = 'CENTRE_ALLOCATED'")).isGreaterThanOrEqualTo(2 * shifts);

        // repeating the confirmation changes nothing
        post("/api/admin/allocations/runs/" + ref + "/confirm", examAdmin, null).expect(200);
        assertThat(count("select count(*) from centre_allocation where centre_id = ?", centre)).isEqualTo(2 * shifts);

        // a new preview skips candidates who already have a centre
        JsonNode again = preview(false);
        assertThat(again.get("lines").findValuesAsText("applicationId")).doesNotContain(String.valueOf(apps.get(0)));
        // with fallback, the overflow candidate goes to the nearest city with space
        JsonNode fb = preview(true);
        assertThat(line(fb, overflow).get("outcome").asText()).isEqualTo("FALLBACK");
        assertThat(line(fb, overflow).get("distanceKm").asInt()).isPositive();
    }

    @Test
    @DisplayName("a preview becomes stale when capacity changes; concurrent confirmations allocate once")
    void staleAndConcurrent() throws Exception {
        long centre = centreIn("Bhubaneswar", 3);
        application("Bhubaneswar");
        application("Bhubaneswar");
        JsonNode run = preview(false);
        JsonNode c = get("/api/admin/centres/" + centre, examAdmin).expect(200).json();
        var body = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.valueToTree(centreBody(c.get("centreCode").asText(), "Bhubaneswar", 3));
        body.withArray("labs").addObject().put("labCode", "LAB-B").put("seats", 4).put("active", true);
        put("/api/admin/centres/" + centre, examAdmin, body).expect(200);
        // a new candidate also arrives, so the stored preview no longer matches the current result
        application("Bhubaneswar");
        assertThat(post("/api/admin/allocations/runs/" + run.get("runRef").asText() + "/confirm", examAdmin, null).expect(409).code())
                .isEqualTo("STALE_PREVIEW");

        String ref = preview(false).get("runRef").asText();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> confirm = () -> post("/api/admin/allocations/runs/" + ref + "/confirm", examAdmin, null).status();
        List<Future<Integer>> fs = pool.invokeAll(List.of(confirm, confirm));
        pool.shutdown();
        for (Future<Integer> f : fs) assertThat(f.get()).isEqualTo(200);
        assertThat(count("select count(*) from centre_allocation where centre_id = ? and status = 'ACTIVE'", centre)).isEqualTo(3);
        assertThat(count("select count(*) from (select seat_key from centre_allocation where seat_key is not null group by seat_key having count(*) > 1)")).isZero();
    }

    @Test
    @DisplayName("reassignment replaces the admit card; cancel revokes it and queues the candidate; manual assign resolves the queue")
    void manualChanges() throws Exception {
        long c1 = centreIn("Patna", 2), c2 = centreIn("Patna", 2);
        long app = application("Patna");
        String ref = preview(false).get("runRef").asText();
        post("/api/admin/allocations/runs/" + ref + "/confirm", examAdmin, null).expect(200);
        long allocId = jdbc.queryForObject("select id from centre_allocation where application_id = ? and status = 'ACTIVE'", Long.class, app);
        long from = jdbc.queryForObject("select centre_id from centre_allocation where id = ?", Long.class, allocId);
        long target = from == c1 ? c2 : c1;
        String oldToken = tokenFor(app);
        assertThat(get("/api/public/admit-cards/verify?token=" + oldToken, null).expect(200).json().get("valid").asBoolean()).isTrue();

        assertThat(post("/api/admin/allocations/" + allocId + "/reassign", examAdmin, json("centreId", target)).expect(400).code())
                .isEqualTo("REASON_REQUIRED");
        JsonNode moved = post("/api/admin/allocations/" + allocId + "/reassign", examAdmin, json("centreId", target, "reason", "Candidate request")).expect(200).json();
        assertThat(moved.get("centreId").asLong()).isEqualTo(target);
        assertThat(active(app)).isEqualTo(1);
        JsonNode oldCheck = get("/api/public/admit-cards/verify?token=" + oldToken, null).expect(200).json();
        assertThat(oldCheck.get("valid").asBoolean()).isFalse();
        assertThat(oldCheck.get("status").asText()).isEqualTo("REPLACED");
        String newToken = tokenFor(app);
        assertThat(get("/api/public/admit-cards/verify?token=" + newToken, null).expect(200).json().get("valid").asBoolean()).isTrue();
        String tampered = newToken.substring(0, newToken.length() - 1) + (newToken.endsWith("0") ? "1" : "0");
        assertThat(get("/api/public/admit-cards/verify?token=" + tampered, null).expect(200).json().get("status").asText()).isEqualTo("TAMPERED");

        // reassigning a stale allocation is rejected
        assertThat(post("/api/admin/allocations/" + allocId + "/reassign", examAdmin, json("centreId", from, "reason", "x")).expect(409).code())
                .isEqualTo("ALLOCATION_NOT_ACTIVE");

        // suspension is blocked while candidates are allotted
        assertThat(post("/api/admin/centres/" + target + "/suspend", admin, json("remarks", "x")).expect(409).code()).isEqualTo("CENTRE_HAS_ALLOCATIONS");

        post("/api/admin/allocations/" + moved.get("id").asLong() + "/cancel", examAdmin, json("reason", "Duplicate application")).expect(200);
        assertThat(active(app)).isZero();
        assertThat(get("/api/public/admit-cards/verify?token=" + newToken, null).expect(200).json().get("status").asText()).isEqualTo("REVOKED");
        assertThat(count("select count(*) from allocation_pending where application_id = ? and status = 'OPEN'", app)).isEqualTo(1);

        post("/api/admin/allocations/manual", examAdmin, json("applicationId", app, "centreId", c1, "reason", "Resolved by admin")).expect(200);
        assertThat(active(app)).isEqualTo(1);
        assertThat(count("select count(*) from allocation_pending where application_id = ? and status = 'OPEN'", app)).isZero();
        assertThat(post("/api/admin/allocations/manual", examAdmin, json("applicationId", app, "centreId", c1, "reason", "again")).expect(409).code())
                .isEqualTo("ALREADY_ALLOCATED");
    }

    @Test
    @DisplayName("candidates see their centre and download only their own valid admit card; exports and reports work")
    void candidateViewAndReports() throws Exception {
        centreIn("Patna", 5);
        long ananya = jdbc.queryForObject("select id from candidate_profile where email = 'ananya.iyer@noep.test'", Long.class);
        long app = applicationFor(ananya, Instant.parse("2026-10-01T00:00:00Z"), "Patna");
        String token = login("ananya.iyer@noep.test", "Demo@12345");
        assertThat(get("/api/candidates/me/allocations", token).expect(200).json().get(0).get("status").asText()).isEqualTo("NOT_YET_ALLOCATED");

        post("/api/admin/allocations/runs/" + preview(false).get("runRef").asText() + "/confirm", examAdmin, null).expect(200);
        JsonNode mine = get("/api/candidates/me/allocations", token).expect(200).json();
        JsonNode entry = null;
        for (JsonNode m : mine) if (m.get("applicationId").asLong() == app) entry = m;
        assertThat(entry).isNotNull();
        assertThat(entry.get("status").asText()).isEqualTo("ALLOCATED");
        assertThat(entry.at("/card/city").asText()).isEqualTo("Patna");
        String cardNo = entry.at("/card/cardNo").asText();

        var res = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/candidates/me/admit-cards/" + cardNo + "/pdf").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(new String(res.getContentAsByteArray(), 0, 4)).isEqualTo("%PDF");

        String vikram = login("vikram.rao@noep.test", "Demo@12345");
        get("/api/candidates/me/admit-cards/" + cardNo + "/pdf", vikram).expect(404);
        get("/api/admin/allocations/exams/" + gate, token).expect(403);

        JsonNode overview = get("/api/admin/allocations/exams/" + gate, examAdmin).expect(200).json();
        assertThat(overview.get("allocated").asInt()).isPositive();
        assertThat(overview.get("centres").findValuesAsText("city")).contains("Patna");
        var csv = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/admin/allocations/exams/" + gate + "/export.csv").header("Authorization", "Bearer " + examAdmin)).andReturn().getResponse();
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(csv.getContentAsString()).startsWith("application_number,candidate").contains("Ananya");
    }
}
