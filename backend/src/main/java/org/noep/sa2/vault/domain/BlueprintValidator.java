package org.noep.sa2.vault.domain;

import java.math.BigDecimal;
import java.util.*;

/** Checks that a blueprint is internally consistent before any paper may be generated from it. */
public final class BlueprintValidator {
    private BlueprintValidator() {}

    public static List<String> validate(BlueprintSpec spec, QuestionTypes types, Set<String> knownSubjects) {
        List<String> e = new ArrayList<>();
        if (spec.durationMinutes() < 15 || spec.durationMinutes() > 600) e.add("duration must be between 15 and 600 minutes");
        if (spec.sets() < 1 || spec.sets() > 6) e.add("number of sets must be between 1 and 6");
        if (spec.sections() == null || spec.sections().isEmpty()) {
            e.add("at least one section is required");
            return e;
        }
        if (spec.sections().size() > 12) e.add("at most 12 sections are allowed");
        Set<String> codes = new HashSet<>();
        BigDecimal computed = BigDecimal.ZERO;
        for (BlueprintSpec.Section s : spec.sections()) {
            String p = "Section " + s.code() + ": ";
            if (s.code() == null || !s.code().matches("[A-Z0-9]{1,5}")) e.add("section codes must be 1–5 upper-case letters or digits");
            else if (!codes.add(s.code())) e.add("section code " + s.code() + " is used twice");
            if (s.title() == null || s.title().isBlank()) e.add(p + "title is required");
            if (s.subjectCode() == null || !knownSubjects.contains(s.subjectCode())) e.add(p + "unknown subject " + s.subjectCode());
            if (s.questionTypes() == null || s.questionTypes().isEmpty()) e.add(p + "at least one question type is required");
            if (s.count() < 1 || s.count() > 200) e.add(p + "question count must be between 1 and 200");
            if (s.attempt() != null && (s.attempt() < 1 || s.attempt() > s.count())) e.add(p + "attempt must be between 1 and the question count");
            if (s.marksPerQuestion() == null || s.marksPerQuestion().signum() <= 0) e.add(p + "marks per question must be positive");
            BigDecimal neg = s.negativeMarks() == null ? BigDecimal.ZERO : s.negativeMarks();
            if (neg.signum() < 0) e.add(p + "negative marks cannot be below zero");
            if (s.marksPerQuestion() != null && neg.compareTo(s.marksPerQuestion()) > 0) e.add(p + "negative marks cannot exceed the marks per question");
            if (neg.signum() > 0 && s.questionTypes() != null && s.questionTypes().stream().anyMatch(t -> !types.handler(t).objective())) {
                e.add(p + "negative marking applies only to objective question types");
            }
            if (s.attempt() != null && s.attempt() < s.count() && neg.signum() > 0) e.add(p + "optional (attempt N of M) sections cannot use negative marking");
            if (s.difficulty() != null && s.difficulty().values().stream().anyMatch(Objects::isNull)) {
                e.add(p + "difficulty counts must be whole numbers");
            } else if (s.difficulty() != null && !s.difficulty().isEmpty()) {
                int sum = s.difficulty().values().stream().mapToInt(Integer::intValue).sum();
                if (s.difficulty().values().stream().anyMatch(v -> v < 0)) e.add(p + "difficulty counts cannot be negative");
                if (sum != s.count()) e.add(p + "difficulty distribution adds up to " + sum + " but the section has " + s.count() + " questions");
            }
            if (s.topics() != null && s.topics().entrySet().stream().anyMatch(t -> t.getValue() == null || t.getKey() == null || t.getKey().isBlank())) {
                e.add(p + "every topic needs a name and a whole-number count (e.g. Algorithms: 2)");
            } else if (s.topics() != null && !s.topics().isEmpty()) {
                int sum = s.topics().values().stream().mapToInt(Integer::intValue).sum();
                if (s.topics().values().stream().anyMatch(v -> v < 1)) e.add(p + "topic counts must be at least 1");
                if (sum > s.count()) e.add(p + "topic distribution asks for " + sum + " questions but the section has " + s.count());
            }
            if (s.marksPerQuestion() != null) computed = computed.add(s.marksPerQuestion().multiply(BigDecimal.valueOf(s.attempted())));
        }
        if (spec.totalMarks() == null || spec.totalMarks().compareTo(computed) != 0) {
            e.add("total marks must equal the sum of attempted questions × marks (" + computed.stripTrailingZeros().toPlainString() + ")");
        }
        return e;
    }

    /** Questions needed from the bank for all sets (worst case: no repetition across sets). */
    public static Map<String, Integer> demand(BlueprintSpec spec) {
        Map<String, Integer> d = new LinkedHashMap<>();
        for (BlueprintSpec.Section s : spec.sections()) {
            d.merge(s.subjectCode(), s.count() * (spec.allowRepeatAcrossSets() ? 1 : spec.sets()), Integer::sum);
        }
        return d;
    }
}
