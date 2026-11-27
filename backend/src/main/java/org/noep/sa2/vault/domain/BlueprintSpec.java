package org.noep.sa2.vault.domain;

import org.noep.sa2.vault.data.Difficulty;
import org.noep.sa2.vault.data.QuestionType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Blueprint: how papers of an exam are assembled. Stored as JSON in an immutable blueprint version.
 *
 * @param sets                  number of equivalent paper sets (A, B, C …)
 * @param allowRepeatAcrossSets whether the same question may appear in more than one set
 */
public record BlueprintSpec(String instructions, int durationMinutes, BigDecimal totalMarks, int sets,
                            boolean allowRepeatAcrossSets, List<Section> sections) {

    /**
     * @param count      questions in the section
     * @param attempt    optional questions: candidates attempt this many of {@code count} (null = all)
     * @param difficulty exact number of questions per difficulty (empty = no constraint; must add up to count)
     * @param topics     exact number of questions per topic (empty = any topic; total at most count)
     */
    public record Section(String code, String title, String instructions, String subjectCode,
                          List<QuestionType> questionTypes, int count, Integer attempt, BigDecimal marksPerQuestion,
                          BigDecimal negativeMarks, Map<Difficulty, Integer> difficulty, Map<String, Integer> topics) {

        public int attempted() {
            return attempt == null ? count : attempt;
        }
    }

    public static String setLabel(int index) {
        return String.valueOf((char) ('A' + index));
    }
}
