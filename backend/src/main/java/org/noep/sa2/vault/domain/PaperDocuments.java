package org.noep.sa2.vault.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.noep.sa2.vault.data.EvaluationMode;
import org.noep.sa2.vault.data.QuestionType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Builds the two documents sealed into the vault for each paper set: the candidate-facing question paper
 * (no answers) and the answer key with model answers, rubrics, marks and negative marking. They are kept in
 * separate vault compartments under separate keys.
 */
public final class PaperDocuments {
    private PaperDocuments() {}

    public record Item(int position, String questionCode, QuestionType type, EvaluationMode evaluationMode,
                       BigDecimal marks, BigDecimal negativeMarks, JsonNode body, Map<String, JsonNode> translations) {}

    public record Section(String code, String title, String instructions, Integer attemptCount, List<Item> items) {}

    public record SetContent(String paperRef, int paperVersion, String examCode, String paperCode, String title,
                             String setLabel, int durationMinutes, BigDecimal totalMarks, String instructions,
                             List<Section> sections) {}

    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    public static ObjectNode questionPaper(SetContent s, QuestionTypes types) {
        ObjectNode root = header(s, "QUESTION_PAPER");
        ArrayNode secs = root.putArray("sections");
        for (Section sec : s.sections()) {
            ObjectNode so = section(sec, secs);
            ArrayNode items = so.putArray("questions");
            for (Item it : sec.items()) {
                ObjectNode io = items.addObject();
                io.put("q", it.position());
                io.put("type", it.type().name());
                io.put("marks", it.marks());
                io.put("negativeMarks", it.negativeMarks());
                io.set("content", types.handler(it.type()).candidateView(it.body()));
                if (it.translations() != null && !it.translations().isEmpty()) {
                    ObjectNode tr = io.putObject("translations");
                    it.translations().forEach((lang, body) -> tr.set(lang, types.handler(it.type()).candidateView(body)));
                }
            }
        }
        return root;
    }

    public static ObjectNode answerKey(SetContent s, QuestionTypes types) {
        ObjectNode root = header(s, "ANSWER_KEY");
        ArrayNode secs = root.putArray("sections");
        for (Section sec : s.sections()) {
            ObjectNode so = section(sec, secs);
            so.put("evaluationInstruction", sec.attemptCount() != null && sec.attemptCount() < sec.items().size()
                    ? "Evaluate the first " + sec.attemptCount() + " attempted questions only" : "Evaluate all questions");
            ArrayNode items = so.putArray("answers");
            for (Item it : sec.items()) {
                ObjectNode io = items.addObject();
                io.put("q", it.position());
                io.put("questionCode", it.questionCode());
                io.put("type", it.type().name());
                io.put("evaluation", it.evaluationMode().name());
                io.put("marks", it.marks());
                io.put("negativeMarks", it.negativeMarks());
                io.set("key", types.handler(it.type()).answerKey(it.body()));
                if (it.body().hasNonNull("explanation")) io.set("explanation", it.body().get("explanation"));
            }
        }
        return root;
    }

    private static ObjectNode header(SetContent s, String kind) {
        ObjectNode root = F.objectNode();
        root.put("document", kind);
        root.put("paperRef", s.paperRef());
        root.put("paperVersion", s.paperVersion());
        root.put("examCode", s.examCode());
        root.put("paperCode", s.paperCode());
        root.put("title", s.title());
        root.put("set", s.setLabel());
        root.put("durationMinutes", s.durationMinutes());
        root.put("totalMarks", s.totalMarks());
        if (s.instructions() != null) root.put("instructions", s.instructions());
        return root;
    }

    private static ObjectNode section(Section sec, ArrayNode secs) {
        ObjectNode so = secs.addObject();
        so.put("code", sec.code());
        so.put("title", sec.title());
        if (sec.instructions() != null) so.put("instructions", sec.instructions());
        so.put("questionCount", sec.items().size());
        if (sec.attemptCount() != null) so.put("attempt", sec.attemptCount());
        return so;
    }
}
