package org.noep.sa4.evaluation.domain;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.*;

/**
 * Objective scoring, one question at a time (pure logic). Full marks for a correct answer, minus the configured
 * negative marks for a wrong attempt, zero when unanswered. A question dropped after a challenge ({"bonus":true})
 * gives full marks to everyone.
 */
public final class Scorer {
    private Scorer() {}

    public static final String CORRECT = "CORRECT", WRONG = "WRONG", UNANSWERED = "UNANSWERED", BONUS = "BONUS",
            NOT_COUNTED = "NOT_COUNTED", PENDING = "PENDING", MARKED = "MARKED";

    public record Outcome(String outcome, BigDecimal awarded) {}

    public static boolean answered(JsonNode a) {
        if (a == null || a.isNull() || a.isMissingNode()) return false;
        if (a.isTextual()) return !a.asText().isBlank();
        if (a.isArray() || a.isObject()) return !a.isEmpty();
        return true;
    }

    public static Outcome score(AnswerKeyDoc.Item item, JsonNode answer) {
        JsonNode key = item.key();
        if (key != null && key.path("bonus").asBoolean(false)) return new Outcome(BONUS, item.marks());
        if (!answered(answer)) return new Outcome(UNANSWERED, BigDecimal.ZERO);
        boolean ok = correct(item.type(), key, answer);
        if (ok) return new Outcome(CORRECT, item.marks());
        BigDecimal neg = item.negativeMarks() == null ? BigDecimal.ZERO : item.negativeMarks();
        return new Outcome(WRONG, neg.signum() > 0 ? neg.negate() : BigDecimal.ZERO);
    }

    static boolean correct(String type, JsonNode key, JsonNode a) {
        switch (type) {
            case "SINGLE_CORRECT", "ASSERTION_REASON" -> {
                JsonNode c = key.path("correct");
                if (c.isArray()) {                       // more than one option accepted after a challenge
                    for (JsonNode x : c) if (x.asText().equalsIgnoreCase(a.asText())) return true;
                    return false;
                }
                return c.asText().equalsIgnoreCase(a.asText());
            }
            case "TRUE_FALSE" -> {
                return key.path("correct").isBoolean() && a.isBoolean() ? key.get("correct").asBoolean() == a.asBoolean()
                        : key.path("correct").asText().equalsIgnoreCase(a.asText());
            }
            case "MULTIPLE_CORRECT" -> {
                return set(key.path("correct")).equals(set(a));
            }
            case "NUMERICAL" -> {
                try {
                    double v = Double.parseDouble(a.asText().trim());
                    double k = key.path("answer").asDouble();
                    double tol = key.path("tolerance").asDouble(0);
                    return Math.abs(v - k) <= tol + 1e-9;
                } catch (NumberFormatException e) {
                    return false;
                }
            }
            case "FILL_BLANK" -> {
                boolean cs = key.path("caseSensitive").asBoolean(false);
                String given = a.asText().trim().replaceAll("\\s+", " ");
                for (JsonNode acc : key.path("acceptedAnswers")) {
                    String x = acc.asText().trim().replaceAll("\\s+", " ");
                    if (cs ? x.equals(given) : x.equalsIgnoreCase(given)) return true;
                }
                return false;
            }
            case "MATCHING" -> {
                JsonNode pairs = key.path("pairs");
                if (!a.isObject() || pairs.size() != a.size()) return false;
                Iterator<String> it = pairs.fieldNames();
                while (it.hasNext()) {
                    String l = it.next();
                    if (!pairs.get(l).asText().equalsIgnoreCase(a.path(l).asText())) return false;
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static Set<String> set(JsonNode n) {
        Set<String> s = new TreeSet<>();
        if (n.isArray()) n.forEach(x -> s.add(x.asText().toUpperCase()));
        else if (n.isTextual()) s.add(n.asText().toUpperCase());
        return s;
    }

    /**
     * Which attempted questions count in a section limited to "attempt any N": the first N attempted, in question
     * order. Returns the question keys that do NOT count.
     */
    public static Set<String> notCounted(AnswerKeyDoc.Section s, Map<String, JsonNode> answers) {
        Set<String> out = new HashSet<>();
        if (s.attempt() == null) return out;
        int seen = 0;
        for (AnswerKeyDoc.Item i : s.items()) {
            if (!answered(answers.get(i.questionKey()))) continue;
            seen++;
            if (seen > s.attempt()) out.add(i.questionKey());
        }
        return out;
    }
}
