package org.noep.sa1;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.ApiTestBase;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Papers / subjects (GATE, JEE Main)")
class PaperSelectionTest extends ApiTestBase {

    private JsonNode savePrefs(String token, long app, JsonNode detail, List<String> papers, int expect) throws Exception {
        var body = mapper.createObjectNode();
        body.putArray("cityIds").add(detail.get("availableCities").get(0).get("id").asLong());
        if (papers != null) {
            var arr = body.putArray("paperCodes");
            papers.forEach(arr::add);
        }
        return put("/api/applications/" + app + "/city-preferences", token, body).expect(expect).json();
    }

    @Test
    @DisplayName("paper choice is required and validated, the fee is charged per paper, and papers lock once paid")
    void gatePapers() throws Exception {
        Registered r = register("999912340001", "GEN", false);
        long app = createApplication(r.token(), "GATE-27", "GRADUATION");
        fetchDocuments(r.token(), app);
        JsonNode d = evaluate(r.token(), app);
        assertThat(d.get("status").asText()).as("eligibility: %s", d.get("eligibility")).isEqualTo("ELIGIBLE");
        assertThat(d.at("/papers/maxPapers").asInt()).isEqualTo(2);
        assertThat(d.at("/papers/available").findValuesAsText("code")).contains("CS", "ME", "CE");

        assertThat(savePrefs(r.token(), app, d, null, 400).get("code").asText()).isEqualTo("PAPER_REQUIRED");
        assertThat(savePrefs(r.token(), app, d, List.of("CS", "ME", "CE"), 400).get("code").asText()).isEqualTo("TOO_MANY_PAPERS");
        assertThat(savePrefs(r.token(), app, d, List.of("ZZ"), 400).get("code").asText()).isEqualTo("INVALID_PAPER");
        assertThat(savePrefs(r.token(), app, d, List.of("CS", "CS"), 400).get("code").asText()).isEqualTo("DUPLICATE_PAPER");
        // fee cannot be assessed before a paper is chosen
        assertThat(post("/api/applications/" + app + "/fee", r.token(), null).expect(422).code()).isIn("PAPER_REQUIRED", "NOT_ELIGIBLE");

        savePrefs(r.token(), app, d, List.of("CS"), 200);
        JsonNode one = post("/api/applications/" + app + "/fee", r.token(), null).expect(200).json();
        long perPaper = one.at("/fee/perPaperFeePaise").asLong();
        assertThat(one.at("/fee/finalFeePaise").asLong()).isEqualTo(perPaper);
        assertThat(one.at("/fee/papers").asInt()).isEqualTo(1);

        // choosing a second paper resets the unpaid fee; the new assessment charges two papers
        JsonNode changed = savePrefs(r.token(), app, d, List.of("CS", "DA"), 200);
        assertThat(changed.hasNonNull("fee")).isFalse();
        assertThat(changed.get("nextStep").asText()).isEqualTo("REVIEW_FEE");
        assertThat(changed.at("/papers/selected").findValuesAsText("code")).containsExactly("CS", "DA");
        JsonNode two = post("/api/applications/" + app + "/fee", r.token(), null).expect(200).json();
        assertThat(two.at("/fee/finalFeePaise").asLong()).isEqualTo(2 * perPaper);
        assertThat(two.at("/fee/papers").asInt()).isEqualTo(2);

        JsonNode order = createOrder(r.token(), app, "key-gate-papers-1");
        assertThat(order.get("amountPaise").asLong()).isEqualTo(2 * perPaper);
        pay(order.get("providerOrderId").asText(), "SUCCESS", "NORMAL");

        // after payment the papers are locked, but the same papers may be re-sent with other cities
        assertThat(savePrefs(r.token(), app, d, List.of("CS"), 409).get("code").asText()).isEqualTo("PAPERS_LOCKED");
        savePrefs(r.token(), app, d, List.of("CS", "DA"), 200);

        JsonNode submitted = post("/api/applications/" + app + "/submit", r.token(), null).expect(200).json();
        assertThat(submitted.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(count("select count(*) from application_paper where application_id = ?", app)).isEqualTo(2);
    }

    @Test
    @DisplayName("exams without a paper choice reject paper codes")
    void noPapersOffered() throws Exception {
        Registered r = register("999912340002", "GEN", false);
        long app = createApplication(r.token(), "SSC-CGL-27", "GRADUATION");
        fetchDocuments(r.token(), app);
        JsonNode d = evaluate(r.token(), app);
        assertThat(d.at("/papers/maxPapers").asInt()).isZero();
        assertThat(savePrefs(r.token(), app, d, List.of("CS"), 400).get("code").asText()).isEqualTo("PAPERS_NOT_OFFERED");
    }
}
