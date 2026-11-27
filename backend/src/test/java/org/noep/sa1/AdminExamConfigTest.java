package org.noep.sa1;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.ApiTestBase;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Admin examination configuration")
class AdminExamConfigTest extends ApiTestBase {

    /** Turns an admin ExamView into the upsert request the admin UI sends. */
    private ObjectNode toRequest(JsonNode exam) {
        ObjectNode r = mapper.createObjectNode();
        for (String f : new String[]{"code", "examBodyCode", "seriesCode", "name", "description", "eligibilitySummary",
                "requiredQualification", "instructions", "applicationOpenAt", "applicationCloseAt", "baseFeePaise",
                "allowMultipleApplications", "languages", "requiredDocuments", "feeRules"}) {
            r.set(f, exam.get(f));
        }
        ArrayNode cities = r.putArray("cities");
        exam.get("cities").forEach(c -> cities.addObject().put("cityName", c.get("cityName").asText())
                .put("stateName", c.get("stateName").asText()).put("active", c.get("active").asBoolean()));
        return r;
    }

    @Test
    @DisplayName("saving an unchanged examination succeeds; documents and fee rules can be edited in place")
    void updateExamInPlace() throws Exception {
        String admin = adminLogin("examadmin", "Exam@12345");
        long id = examId("CUET-UG-27");
        JsonNode exam = get("/api/admin/exams/" + id, admin).expect(200).json();

        // unchanged save (regression: used to fail with a unique-constraint conflict)
        put("/api/admin/exams/" + id, admin, toRequest(exam)).expect(200);

        ObjectNode changed = toRequest(exam);
        ((ObjectNode) changed.get("feeRules").get(0)).put("adjustmentValue", 85000);
        ((ArrayNode) changed.get("requiredDocuments")).remove(3);
        ((ObjectNode) changed.get("requiredDocuments").get(0)).put("mandatory", false);
        JsonNode saved = put("/api/admin/exams/" + id, admin, changed).expect(200).json();
        assertThat(saved.at("/feeRules/0/adjustmentValue").asLong()).isEqualTo(85000);
        assertThat(saved.get("requiredDocuments")).hasSize(3);
        assertThat(saved.at("/requiredDocuments/0/mandatory").asBoolean()).isFalse();

        // a city removed from the request is deactivated, not deleted
        ObjectNode fewerCities = toRequest(saved);
        ((ArrayNode) fewerCities.get("cities")).remove(0);
        JsonNode afterCities = put("/api/admin/exams/" + id, admin, fewerCities).expect(200).json();
        assertThat(afterCities.get("cities")).hasSize(saved.get("cities").size());
        assertThat(afterCities.get("cities").findValuesAsText("active")).contains("false");

        // code cannot be changed; duplicate fee codes rejected
        ObjectNode badCode = toRequest(saved);
        badCode.put("code", "OTHER-CODE");
        assertThat(put("/api/admin/exams/" + id, admin, badCode).expect(400).code()).isEqualTo("EXAM_CODE_IMMUTABLE");
        ObjectNode dupFee = toRequest(saved);
        ((ArrayNode) dupFee.get("feeRules")).add(dupFee.get("feeRules").get(0).deepCopy());
        assertThat(put("/api/admin/exams/" + id, admin, dupFee).expect(400).code()).isEqualTo("DUPLICATE_FEE_RULE");
    }
}
