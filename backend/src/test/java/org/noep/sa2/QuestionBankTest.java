package org.noep.sa2;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.support.VaultTestBase;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA2 – question bank, versioning, moderation and translation")
class QuestionBankTest extends VaultTestBase {

    @Test
    @DisplayName("type-specific validation for every question format")
    void validation() throws Exception {
        String setter = staff("setter.cs");
        assertThat(createQuestion(setter, "CS", "T", version("SINGLE_CORRECT", "EASY", 2, 0, single("Bad key", "Z"))).expect(400).code())
                .isEqualTo("QUESTION_INVALID");
        ObjectNode multi = single("All correct?", "A");
        multi.putArray("correct").add("A").add("B").add("C").add("D");
        createQuestion(setter, "CS", "T", version("MULTIPLE_CORRECT", "EASY", 2, 0, multi)).expect(400);
        ObjectNode desc = mapper.createObjectNode().put("stem", "Explain").put("modelAnswer", "Because");
        desc.putArray("rubric").addObject().put("criterion", "Idea").put("marks", 3);
        JsonNode errs = createQuestion(setter, "CS", "T", version("SHORT_ANSWER", "EASY", 5, 1, desc)).expect(400).json().at("/details/errors");
        assertThat(errs.toString()).contains("rubric marks").contains("negative marking applies only to objective");
        ObjectNode fill = mapper.createObjectNode().put("stem", "No blank here");
        fill.putArray("answers").add("x");
        createQuestion(setter, "CS", "T", version("FILL_BLANK", "EASY", 1, 0, fill)).expect(400);
        ObjectNode num = mapper.createObjectNode().put("stem", "2+2?").put("answer", 4).put("tolerance", 0);
        createQuestion(setter, "CS", "T", version("NUMERICAL", "EASY", 1, 0, num)).expect(201);
        ObjectNode tf = mapper.createObjectNode().put("stem", "Is 2 even?").put("correct", true);
        createQuestion(setter, "GA", "T", version("TRUE_FALSE", "EASY", 1, 0, tf)).expect(201);
        ObjectNode ar = mapper.createObjectNode().put("assertion", "A").put("reason", "R").put("correct", "E");
        createQuestion(setter, "GA", "T", version("ASSERTION_REASON", "EASY", 1, 0, ar)).expect(400);
        ObjectNode match = mapper.createObjectNode().put("stem", "Match");
        match.putArray("left").add(mapper.createObjectNode().put("key", "1").put("text", "a")).add(mapper.createObjectNode().put("key", "2").put("text", "b"));
        match.putArray("right").add(mapper.createObjectNode().put("key", "x").put("text", "X")).add(mapper.createObjectNode().put("key", "y").put("text", "Y"));
        match.putObject("pairs").put("1", "x");
        createQuestion(setter, "CS", "T", version("MATCHING", "EASY", 1, 0, match)).expect(400);
        match.withObject("pairs").put("2", "y");
        createQuestion(setter, "CS", "T", version("MATCHING", "EASY", 1, 0, match)).expect(201);
    }

    @Test
    @DisplayName("maker-checker moderation, immutable approved versions, revisions and resubmission")
    void moderationAndVersions() throws Exception {
        // a staff member holding both roles still cannot approve their own question
        String both = approvedStaff(uniqueEmail("both"), List.of("QUESTION_SETTER", "MODERATOR"), List.of("CS"), List.of(), List.of("English"));
        JsonNode d = createQuestion(both, "CS", "Graphs", version("SINGLE_CORRECT", "MEDIUM", 2, 0.5, single("Own question", "C"))).expect(201).json();
        long qid = d.at("/summary/id").asLong(), v1 = d.at("/versions/0/id").asLong();
        post("/api/vault/questions/" + qid + "/submit", both, null).expect(200);
        assertThat(post("/api/vault/moderation/question-versions/" + v1 + "/claim", both, null).expect(403).code()).isEqualTo("SELF_APPROVAL_FORBIDDEN");

        String mod = staff("moderator");
        assertThat(get("/api/vault/moderation/queue", mod).expect(200).json().findValuesAsText("questionCode")).contains(d.at("/summary/questionCode").asText());
        // deciding without claiming is refused
        assertThat(post("/api/vault/moderation/question-versions/" + v1 + "/decision", mod, json("decision", "APPROVE")).expect(409).code()).isEqualTo("NOT_CLAIMED");
        post("/api/vault/moderation/question-versions/" + v1 + "/claim", mod, null).expect(200);
        JsonNode rejected = post("/api/vault/moderation/question-versions/" + v1 + "/decision", mod,
                json("decision", "REQUEST_CHANGES", "comment", "Option C is ambiguous")).expect(200).json();
        assertThat(rejected.at("/versions/0/status").asText()).isEqualTo("REJECTED");
        // revise and resubmit the same version
        put("/api/vault/questions/" + qid + "/draft", both, version("SINGLE_CORRECT", "MEDIUM", 2, 0.5, single("Own question, clarified", "C"))).expect(200);
        post("/api/vault/questions/" + qid + "/submit", both, null).expect(200);
        post("/api/vault/moderation/question-versions/" + v1 + "/claim", mod, null).expect(200);
        JsonNode approved = post("/api/vault/moderation/question-versions/" + v1 + "/decision", mod, json("decision", "APPROVE", "checklist", List.of("content"))).expect(200).json();
        assertThat(approved.at("/summary/approvedVersionNo").asInt()).isEqualTo(1);
        assertThat(approved.get("moderation").findValuesAsText("decision")).contains("REQUEST_CHANGES (v1)", "APPROVE (v1)");

        // an approved version is never edited in place
        assertThat(put("/api/vault/questions/" + qid + "/draft", both, version("SINGLE_CORRECT", "MEDIUM", 2, 0.5, single("Silent change", "A")))
                .expect(409).code()).isEqualTo("VERSION_LOCKED");
        JsonNode v2 = post("/api/vault/questions/" + qid + "/versions", both, version("SINGLE_CORRECT", "HARD", 2, 0.5, single("Version two", "D"))).expect(200).json();
        assertThat(v2.at("/summary/latestVersionNo").asInt()).isEqualTo(2);
        assertThat(v2.at("/summary/approvedVersionNo").asInt()).isEqualTo(1); // v1 stays in use until v2 is approved
        long v2id = v2.at("/versions/1/id").asLong();
        post("/api/vault/questions/" + qid + "/submit", both, null).expect(200);
        post("/api/vault/moderation/question-versions/" + v2id + "/claim", mod, null).expect(200);
        JsonNode after = post("/api/vault/moderation/question-versions/" + v2id + "/decision", mod, json("decision", "APPROVE")).expect(200).json();
        assertThat(after.get("versions").findValuesAsText("status")).containsExactly("SUPERSEDED", "APPROVED");

        // another setter without the subject cannot touch it
        put("/api/vault/questions/" + qid + "/draft", staff("setter.phy"), version("SINGLE_CORRECT", "EASY", 1, 0, single("x", "A"))).expect(403);
    }

    @Test
    @DisplayName("translations: language and subject authorisation, identical answer key, separate reviewer")
    void translations() throws Exception {
        String setter = staff("setter.cs");
        JsonNode q = approvedQuestion(setter, "GA", "Verbal Ability", version("SINGLE_CORRECT", "EASY", 1, 0, single("Pick the synonym of quick", "B")));
        long vid = q.at("/versions/0/id").asLong();
        String translator = staff("translator");
        assertThat(get("/api/vault/translations/worklist", translator).expect(200).json().findValuesAsText("questionCode"))
                .contains(q.at("/summary/questionCode").asText());
        // translator does not know Bengali
        assertThat(post("/api/vault/translations", translator, json("questionVersionId", vid, "language", "Bengali", "body", single("x", "B")))
                .expect(403).code()).isEqualTo("LANGUAGE_NOT_AUTHORISED");
        // answer key must not change
        assertThat(post("/api/vault/translations", translator, json("questionVersionId", vid, "language", "Hindi", "body", single("तेज़ का पर्याय", "C")))
                .expect(400).code()).isEqualTo("TRANSLATION_INVALID");
        JsonNode t = post("/api/vault/translations", translator, json("questionVersionId", vid, "language", "Hindi", "body", single("तेज़ का पर्याय चुनिए", "B")))
                .expect(200).json();
        post("/api/vault/translations/" + t.get("id").asLong() + "/submit", translator, null).expect(200);
        JsonNode reviewed = post("/api/vault/translations/" + t.get("id").asLong() + "/review", staff("moderator"), json("decision", "APPROVE")).expect(200).json();
        assertThat(reviewed.get("status").asText()).isEqualTo("APPROVED");
        assertThat(get("/api/vault/questions/" + q.at("/summary/id").asLong(), setter).expect(200).json().get("translations")
                .findValuesAsText("language")).contains("Hindi");
    }
}
