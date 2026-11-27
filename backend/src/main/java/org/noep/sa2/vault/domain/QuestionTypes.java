package org.noep.sa2.vault.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.noep.sa2.vault.data.EvaluationMode;
import org.noep.sa2.vault.data.QuestionType;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Extensible question-type model. Each type is a {@link Handler} that validates its own JSON body, produces the
 * candidate-facing view (answers removed) and the answer-key entry. Adding a format = adding a handler; the
 * question bank, moderation, assembly and vault code do not change.
 *
 * <p>Bodies (all with a "stem" unless noted, and an optional "explanation"):
 * <ul>
 *   <li>SINGLE_CORRECT: options [{key,text}] 2–8, correct "B"</li>
 *   <li>MULTIPLE_CORRECT: options, correct ["A","C"] (≥1)</li>
 *   <li>TRUE_FALSE: correct true|false</li>
 *   <li>FILL_BLANK: stem contains "___", answers ["..."] (accepted answers), caseSensitive</li>
 *   <li>NUMERICAL: answer number, tolerance ≥ 0, unit</li>
 *   <li>MATCHING: left [{key,text}], right [{key,text}], pairs {leftKey: rightKey} covering every left item</li>
 *   <li>ASSERTION_REASON: assertion, reason, correct A–D (standard four options)</li>
 *   <li>SHORT_ANSWER / LONG_ANSWER: modelAnswer, rubric [{criterion, marks}] whose marks add up to the question's marks, wordLimit</li>
 * </ul>
 */
@Component
public class QuestionTypes {

    public interface Handler {
        QuestionType type();

        /** Auto-evaluable from the answer key alone. */
        boolean objective();

        Set<EvaluationMode> allowedModes();

        List<String> validate(JsonNode body, double marks);

        ObjectNode candidateView(JsonNode body);

        ObjectNode answerKey(JsonNode body);
    }

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    public static final List<String> ASSERTION_REASON_OPTIONS = List.of(
            "A: Both A and R are true and R is the correct explanation of A",
            "B: Both A and R are true but R is not the correct explanation of A",
            "C: A is true but R is false",
            "D: A is false but R is true");

    private final Map<QuestionType, Handler> handlers = new EnumMap<>(QuestionType.class);

    public QuestionTypes() {
        register(new ChoiceHandler(QuestionType.SINGLE_CORRECT, false));
        register(new ChoiceHandler(QuestionType.MULTIPLE_CORRECT, true));
        register(new TrueFalseHandler());
        register(new FillBlankHandler());
        register(new NumericalHandler());
        register(new MatchingHandler());
        register(new AssertionReasonHandler());
        register(new DescriptiveHandler(QuestionType.SHORT_ANSWER, 300));
        register(new DescriptiveHandler(QuestionType.LONG_ANSWER, 1500));
    }

    public final void register(Handler h) {
        handlers.put(h.type(), h);
    }

    public Handler handler(QuestionType type) {
        Handler h = handlers.get(type);
        if (h == null) throw new IllegalArgumentException("Unsupported question type " + type);
        return h;
    }

    public Set<QuestionType> supported() {
        return Collections.unmodifiableSet(handlers.keySet());
    }

    // ------------------------------------------------------------------ helpers

    static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText().trim();
    }

    static void requireText(JsonNode body, String field, int max, List<String> errors) {
        String v = text(body, field);
        if (v == null || v.isBlank()) errors.add(field + " is required");
        else if (v.length() > max) errors.add(field + " must be at most " + max + " characters");
    }

    static ObjectNode copyWithout(JsonNode body, String... fields) {
        ObjectNode copy = body.deepCopy();
        for (String f : fields) copy.remove(f);
        copy.remove("explanation");
        return copy;
    }

    static ObjectNode keyed(Object... kv) {
        ObjectNode o = F.objectNode();
        for (int i = 0; i < kv.length; i += 2) o.set((String) kv[i], kv[i + 1] instanceof JsonNode j ? j : F.textNode(String.valueOf(kv[i + 1])));
        return o;
    }

    /** Validates an options array [{key, text}] and returns its keys. */
    static Set<String> options(JsonNode body, String field, int min, int max, List<String> errors) {
        Set<String> keys = new LinkedHashSet<>();
        JsonNode opts = body.get(field);
        if (opts == null || !opts.isArray()) {
            errors.add(field + " must be a list");
            return keys;
        }
        if (opts.size() < min || opts.size() > max) errors.add(field + " must have between " + min + " and " + max + " entries");
        for (JsonNode o : opts) {
            String k = text(o, "key"), t = text(o, "text");
            if (k == null || k.isBlank() || t == null || t.isBlank()) errors.add("every entry of " + field + " needs a key and a text");
            else if (!keys.add(k)) errors.add("duplicate key " + k + " in " + field);
        }
        return keys;
    }

    // ------------------------------------------------------------------ handlers

    static final class ChoiceHandler implements Handler {
        private final QuestionType type;
        private final boolean multiple;

        ChoiceHandler(QuestionType type, boolean multiple) {
            this.type = type;
            this.multiple = multiple;
        }

        public QuestionType type() { return type; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            Set<String> keys = options(body, "options", 2, 8, e);
            JsonNode c = body.get("correct");
            if (multiple) {
                if (c == null || !c.isArray() || c.isEmpty()) e.add("correct must list at least one option key");
                else {
                    Set<String> seen = new HashSet<>();
                    c.forEach(k -> {
                        if (!keys.contains(k.asText())) e.add("correct option " + k.asText() + " is not one of the options");
                        if (!seen.add(k.asText())) e.add("correct option " + k.asText() + " is repeated");
                    });
                    if (!keys.isEmpty() && seen.size() == keys.size()) e.add("not every option can be correct");
                }
            } else if (c == null || !c.isTextual() || !keys.contains(c.asText())) {
                e.add("correct must be exactly one of the option keys");
            }
            return e;
        }

        public ObjectNode candidateView(JsonNode body) { return copyWithout(body, "correct"); }

        public ObjectNode answerKey(JsonNode body) { return keyed("correct", body.get("correct")); }
    }

    static final class TrueFalseHandler implements Handler {
        public QuestionType type() { return QuestionType.TRUE_FALSE; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            if (body.get("correct") == null || !body.get("correct").isBoolean()) e.add("correct must be true or false");
            return e;
        }

        public ObjectNode candidateView(JsonNode body) { return copyWithout(body, "correct"); }

        public ObjectNode answerKey(JsonNode body) { return keyed("correct", body.get("correct")); }
    }

    static final class FillBlankHandler implements Handler {
        public QuestionType type() { return QuestionType.FILL_BLANK; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO, EvaluationMode.HYBRID); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            String stem = text(body, "stem");
            if (stem != null && !stem.contains("___")) e.add("stem must mark the blank with ___");
            JsonNode a = body.get("answers");
            if (a == null || !a.isArray() || a.isEmpty()) e.add("answers must list at least one accepted answer");
            else a.forEach(x -> { if (x.asText().isBlank()) e.add("accepted answers cannot be blank"); });
            return e;
        }

        public ObjectNode candidateView(JsonNode body) { return copyWithout(body, "answers", "caseSensitive"); }

        public ObjectNode answerKey(JsonNode body) {
            return keyed("acceptedAnswers", body.get("answers"), "caseSensitive", F.booleanNode(body.path("caseSensitive").asBoolean(false)));
        }
    }

    static final class NumericalHandler implements Handler {
        public QuestionType type() { return QuestionType.NUMERICAL; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            if (body.get("answer") == null || !body.get("answer").isNumber()) e.add("answer must be a number");
            JsonNode t = body.get("tolerance");
            if (t != null && (!t.isNumber() || t.asDouble() < 0)) e.add("tolerance must be a non-negative number");
            return e;
        }

        public ObjectNode candidateView(JsonNode body) { return copyWithout(body, "answer", "tolerance"); }

        public ObjectNode answerKey(JsonNode body) {
            return keyed("answer", body.get("answer"), "tolerance", F.numberNode(body.path("tolerance").asDouble(0)),
                    "unit", F.textNode(body.path("unit").asText("")));
        }
    }

    static final class MatchingHandler implements Handler {
        public QuestionType type() { return QuestionType.MATCHING; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            Set<String> left = options(body, "left", 2, 10, e);
            Set<String> right = options(body, "right", 2, 12, e);
            JsonNode pairs = body.get("pairs");
            if (pairs == null || !pairs.isObject()) e.add("pairs must map every left key to a right key");
            else {
                for (String l : left) {
                    JsonNode r = pairs.get(l);
                    if (r == null || !right.contains(r.asText())) e.add("left item " + l + " must be paired with one of the right keys");
                }
                pairs.fieldNames().forEachRemaining(k -> { if (!left.contains(k)) e.add("pairs contains unknown left key " + k); });
            }
            return e;
        }

        public ObjectNode candidateView(JsonNode body) { return copyWithout(body, "pairs"); }

        public ObjectNode answerKey(JsonNode body) { return keyed("pairs", body.get("pairs")); }
    }

    static final class AssertionReasonHandler implements Handler {
        public QuestionType type() { return QuestionType.ASSERTION_REASON; }
        public boolean objective() { return true; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.AUTO); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "assertion", 3000, e);
            requireText(body, "reason", 3000, e);
            String c = text(body, "correct");
            if (c == null || !Set.of("A", "B", "C", "D").contains(c)) e.add("correct must be A, B, C or D");
            return e;
        }

        public ObjectNode candidateView(JsonNode body) {
            ObjectNode v = copyWithout(body, "correct");
            ArrayNode opts = v.putArray("options");
            ASSERTION_REASON_OPTIONS.forEach(opts::add);
            return v;
        }

        public ObjectNode answerKey(JsonNode body) { return keyed("correct", body.get("correct")); }
    }

    static final class DescriptiveHandler implements Handler {
        private final QuestionType type;
        private final int defaultWordLimit;

        DescriptiveHandler(QuestionType type, int defaultWordLimit) {
            this.type = type;
            this.defaultWordLimit = defaultWordLimit;
        }

        public QuestionType type() { return type; }
        public boolean objective() { return false; }
        public Set<EvaluationMode> allowedModes() { return EnumSet.of(EvaluationMode.MANUAL, EvaluationMode.HYBRID); }

        public List<String> validate(JsonNode body, double marks) {
            List<String> e = new ArrayList<>();
            requireText(body, "stem", 5000, e);
            requireText(body, "modelAnswer", 10000, e);
            JsonNode rubric = body.get("rubric");
            if (rubric == null || !rubric.isArray() || rubric.isEmpty()) {
                e.add("rubric must list at least one criterion with marks");
            } else {
                double sum = 0;
                for (JsonNode r : rubric) {
                    if (text(r, "criterion") == null || text(r, "criterion").isBlank()) e.add("every rubric criterion needs a description");
                    if (!r.path("marks").isNumber() || r.path("marks").asDouble() <= 0) e.add("every rubric criterion needs positive marks");
                    sum += r.path("marks").asDouble();
                }
                if (Math.abs(sum - marks) > 0.001) e.add("rubric marks (" + sum + ") must add up to the question's marks (" + marks + ")");
            }
            JsonNode wl = body.get("wordLimit");
            if (wl != null && (!wl.isInt() || wl.asInt() < 10)) e.add("wordLimit must be an integer of at least 10");
            return e;
        }

        public ObjectNode candidateView(JsonNode body) {
            ObjectNode v = copyWithout(body, "modelAnswer", "rubric");
            if (!v.has("wordLimit")) v.put("wordLimit", defaultWordLimit);
            return v;
        }

        public ObjectNode answerKey(JsonNode body) {
            return keyed("modelAnswer", body.get("modelAnswer"), "rubric", body.get("rubric"));
        }
    }
}
