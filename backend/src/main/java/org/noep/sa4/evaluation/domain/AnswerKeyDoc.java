package org.noep.sa4.evaluation.domain;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A parsed answer-key document (one paper set) as exported by the paper vault. */
public record AnswerKeyDoc(String paperRef, int paperVersion, String setLabel, List<Section> sections) {

    public record Item(String questionKey, String sectionCode, String type, String evaluation, BigDecimal marks, BigDecimal negativeMarks,
                       JsonNode key, String questionCode) {
        public boolean manual() {
            return "MANUAL".equals(evaluation) || "SHORT_ANSWER".equals(type) || "LONG_ANSWER".equals(type);
        }
    }

    public record Section(String code, String title, Integer attempt, List<Item> items) {}

    public static String questionKey(String section, int q) {
        return section + "-" + q;
    }

    public static AnswerKeyDoc parse(JsonNode doc) {
        List<Section> secs = new ArrayList<>();
        for (JsonNode s : doc.path("sections")) {
            String code = s.path("code").asText();
            List<Item> items = new ArrayList<>();
            for (JsonNode a : s.path("answers")) {
                items.add(new Item(questionKey(code, a.path("q").asInt()), code, a.path("type").asText(), a.path("evaluation").asText("AUTO"),
                        a.path("marks").decimalValue(), a.path("negativeMarks").decimalValue(), a.path("key"), a.path("questionCode").asText(null)));
            }
            secs.add(new Section(code, s.path("title").asText(code), s.hasNonNull("attempt") ? s.get("attempt").asInt() : null, items));
        }
        return new AnswerKeyDoc(doc.path("paperRef").asText(), doc.path("paperVersion").asInt(), doc.path("set").asText(), secs);
    }

    public Map<String, Item> byKey() {
        Map<String, Item> m = new LinkedHashMap<>();
        sections.forEach(s -> s.items().forEach(i -> m.put(i.questionKey(), i)));
        return m;
    }

    public BigDecimal maxTotal() {
        BigDecimal t = BigDecimal.ZERO;
        for (Section s : sections) {
            List<BigDecimal> marks = s.items().stream().map(Item::marks).sorted((a, b) -> b.compareTo(a)).toList();
            int n = s.attempt() == null ? marks.size() : Math.min(s.attempt(), marks.size());
            for (int i = 0; i < n; i++) t = t.add(marks.get(i));
        }
        return t;
    }
}
