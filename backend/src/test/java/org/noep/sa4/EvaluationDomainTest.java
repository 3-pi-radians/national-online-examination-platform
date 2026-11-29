package org.noep.sa4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa4.evaluation.domain.AnswerKeyDoc;
import org.noep.sa4.evaluation.domain.Normaliser;
import org.noep.sa4.evaluation.domain.Ranker;
import org.noep.sa4.evaluation.domain.Scorer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("SA4 domain: objective scoring, negative marking, attempt limits, normalisation and ranking")
class EvaluationDomainTest {

    static final ObjectMapper M = new ObjectMapper();

    static JsonNode j(String s) {
        try { return M.readTree(s); } catch (Exception e) { throw new RuntimeException(e); }
    }

    static AnswerKeyDoc.Item item(String type, String key, String marks, String neg) {
        return new AnswerKeyDoc.Item("A-1", "A", type, "AUTO", new BigDecimal(marks), new BigDecimal(neg), j(key), "Q-1");
    }

    @Test
    @DisplayName("every objective type: correct, wrong (with negative marks) and unanswered")
    void objectiveTypes() {
        assertThat(Scorer.score(item("SINGLE_CORRECT", "{\"correct\":\"B\"}", "2", "0.66"), j("\"B\"")).awarded()).isEqualByComparingTo("2");
        assertThat(Scorer.score(item("SINGLE_CORRECT", "{\"correct\":\"B\"}", "2", "0.66"), j("\"A\"")).awarded()).isEqualByComparingTo("-0.66");
        assertThat(Scorer.score(item("SINGLE_CORRECT", "{\"correct\":\"B\"}", "2", "0.66"), null).outcome()).isEqualTo("UNANSWERED");
        assertThat(Scorer.score(item("MULTIPLE_CORRECT", "{\"correct\":[\"A\",\"C\"]}", "2", "0"), j("[\"C\",\"A\"]")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("MULTIPLE_CORRECT", "{\"correct\":[\"A\",\"C\"]}", "2", "0"), j("[\"A\"]")).awarded()).isEqualByComparingTo("0");
        assertThat(Scorer.score(item("TRUE_FALSE", "{\"correct\":true}", "1", "0"), j("true")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("TRUE_FALSE", "{\"correct\":true}", "1", "0"), j("false")).outcome()).isEqualTo("WRONG");
        assertThat(Scorer.score(item("NUMERICAL", "{\"answer\":15,\"tolerance\":0.5}", "2", "0"), j("\"15.4\"")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("NUMERICAL", "{\"answer\":15,\"tolerance\":0.5}", "2", "0"), j("\"16\"")).outcome()).isEqualTo("WRONG");
        assertThat(Scorer.score(item("NUMERICAL", "{\"answer\":15}", "2", "0"), j("\"abc\"")).outcome()).isEqualTo("WRONG");
        assertThat(Scorer.score(item("FILL_BLANK", "{\"acceptedAnswers\":[\"7\",\"seven\"],\"caseSensitive\":false}", "1", "0"), j("\" Seven \"")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("MATCHING", "{\"pairs\":{\"1\":\"b\",\"2\":\"c\"}}", "2", "0"), j("{\"2\":\"c\",\"1\":\"b\"}")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("MATCHING", "{\"pairs\":{\"1\":\"b\",\"2\":\"c\"}}", "2", "0"), j("{\"1\":\"b\"}")).outcome()).isEqualTo("WRONG");
        assertThat(Scorer.score(item("ASSERTION_REASON", "{\"correct\":\"A\"}", "1", "0.25"), j("\"C\"")).awarded()).isEqualByComparingTo("-0.25");
        // after a challenge: two options accepted, or the question dropped for everyone
        assertThat(Scorer.score(item("SINGLE_CORRECT", "{\"correct\":[\"B\",\"D\"]}", "2", "0.66"), j("\"D\"")).outcome()).isEqualTo("CORRECT");
        assertThat(Scorer.score(item("SINGLE_CORRECT", "{\"bonus\":true}", "2", "0.66"), null).awarded()).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("'attempt any N' counts only the first N attempted questions")
    void attemptLimit() {
        AnswerKeyDoc.Section s = new AnswerKeyDoc.Section("D", "Descriptive", 2, List.of(
                new AnswerKeyDoc.Item("D-1", "D", "SHORT_ANSWER", "MANUAL", BigDecimal.TEN, BigDecimal.ZERO, j("{}"), null),
                new AnswerKeyDoc.Item("D-2", "D", "SHORT_ANSWER", "MANUAL", BigDecimal.TEN, BigDecimal.ZERO, j("{}"), null),
                new AnswerKeyDoc.Item("D-3", "D", "SHORT_ANSWER", "MANUAL", BigDecimal.TEN, BigDecimal.ZERO, j("{}"), null)));
        assertThat(Scorer.notCounted(s, Map.of("D-1", j("\"x\""), "D-2", j("\"y\""), "D-3", j("\"z\"")))).containsExactly("D-3");
        assertThat(Scorer.notCounted(s, Map.of("D-2", j("\"y\""), "D-3", j("\"z\"")))).isEmpty();
    }

    @Test
    @DisplayName("normalisation is configurable and keeps raw marks separate: none, percentile per shift, z-score")
    void normalisation() {
        List<Normaliser.Input> in = List.of(new Normaliser.Input(1L, "S1", new BigDecimal("40")), new Normaliser.Input(2L, "S1", new BigDecimal("60")),
                new Normaliser.Input(3L, "S2", new BigDecimal("20")), new Normaliser.Input(4L, "S2", new BigDecimal("30")));
        assertThat(Normaliser.normalise("NONE", in).get(2L)).isEqualByComparingTo("60");
        Map<Long, BigDecimal> p = Normaliser.normalise("PERCENTILE", in);
        assertThat(p.get(2L)).isEqualByComparingTo("100");     // top of the harder shift and the easier shift
        assertThat(p.get(4L)).isEqualByComparingTo("100");
        assertThat(p.get(1L)).isEqualByComparingTo("50");
        Map<Long, BigDecimal> z = Normaliser.normalise("Z_SCORE", in);
        assertThat(z.get(2L)).isEqualByComparingTo(z.get(4L));  // each shift's topper maps to the same normalised mark
        assertThat(Normaliser.normalise("Z_SCORE", in)).isEqualTo(z); // reproducible
    }

    @Test
    @DisplayName("ranking uses the configured tie-breaks; full ties share a rank; category ranks are separate")
    void ranking() {
        Instant t = Instant.parse("2027-02-06T05:00:00Z");
        List<Ranker.Candidate> cs = List.of(
                new Ranker.Candidate(1L, "GEN", new BigDecimal("50"), new BigDecimal("40"), 2, LocalDate.of(2001, 1, 1), t),
                new Ranker.Candidate(2L, "OBC", new BigDecimal("50"), new BigDecimal("45"), 3, LocalDate.of(2002, 1, 1), t),
                new Ranker.Candidate(3L, "GEN", new BigDecimal("70"), new BigDecimal("50"), 1, LocalDate.of(2003, 1, 1), t),
                new Ranker.Candidate(4L, "SC", new BigDecimal("30"), new BigDecimal("30"), 0, LocalDate.of(2000, 1, 1), t),
                new Ranker.Candidate(5L, "SC", new BigDecimal("30"), new BigDecimal("30"), 0, LocalDate.of(2000, 1, 1), t));
        Map<Long, Ranker.Ranked> objFirst = Ranker.rank(cs, List.of("OBJECTIVE_MARKS", "FEWER_WRONG"));
        assertThat(objFirst.get(3L).overall()).isEqualTo(1);
        assertThat(objFirst.get(2L).overall()).isEqualTo(2);   // more objective marks wins the tie at 50
        assertThat(objFirst.get(1L).overall()).isEqualTo(3);
        assertThat(objFirst.get(4L).overall()).isEqualTo(4);
        assertThat(objFirst.get(5L).overall()).isEqualTo(4);   // identical on every rule → same rank
        assertThat(objFirst.get(1L).category()).isEqualTo(2);
        assertThat(objFirst.get(2L).category()).isEqualTo(1);
        Map<Long, Ranker.Ranked> fewerWrong = Ranker.rank(cs, List.of("FEWER_WRONG"));
        assertThat(fewerWrong.get(1L).overall()).isEqualTo(2); // fewer wrong answers wins instead
        Map<Long, Ranker.Ranked> older = Ranker.rank(cs, List.of("OLDER_CANDIDATE"));
        assertThat(older.get(1L).overall()).isEqualTo(2);
    }
}
