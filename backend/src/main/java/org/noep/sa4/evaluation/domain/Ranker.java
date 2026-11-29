package org.noep.sa4.evaluation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Merit ranking (pure). Candidates are ordered by normalised marks, then by the examination's tie-break rules in
 * order. Candidates still equal on every rule share a rank (1, 1, 3 …). Category ranks are computed the same way
 * within each category.
 */
public final class Ranker {
    private Ranker() {}

    public static final List<String> TIE_BREAKS = List.of("OBJECTIVE_MARKS", "FEWER_WRONG", "OLDER_CANDIDATE", "EARLIER_SUBMISSION");

    public record Candidate(Long id, String category, BigDecimal normalised, BigDecimal objective, int wrong, LocalDate dateOfBirth,
                            Instant submittedAt) {}

    public record Ranked(Long id, int overall, int category) {}

    public static Map<Long, Ranked> rank(List<Candidate> in, List<String> tieBreaks) {
        Comparator<Candidate> cmp = comparator(tieBreaks);
        Map<Long, Integer> overall = ranks(in, cmp);
        Map<Long, Integer> cat = new HashMap<>();
        Map<String, List<Candidate>> byCat = new TreeMap<>();
        in.forEach(c -> byCat.computeIfAbsent(c.category(), k -> new ArrayList<>()).add(c));
        byCat.values().forEach(g -> cat.putAll(ranks(g, cmp)));
        Map<Long, Ranked> out = new LinkedHashMap<>();
        in.stream().sorted(cmp).forEach(c -> out.put(c.id(), new Ranked(c.id(), overall.get(c.id()), cat.get(c.id()))));
        return out;
    }

    static Comparator<Candidate> comparator(List<String> tieBreaks) {
        Comparator<Candidate> cmp = Comparator.comparing(Candidate::normalised, Comparator.reverseOrder());
        for (String t : tieBreaks) {
            cmp = switch (t) {
                case "OBJECTIVE_MARKS" -> cmp.thenComparing(Candidate::objective, Comparator.nullsLast(Comparator.reverseOrder()));
                case "FEWER_WRONG" -> cmp.thenComparingInt(Candidate::wrong);
                case "OLDER_CANDIDATE" -> cmp.thenComparing(Candidate::dateOfBirth, Comparator.nullsLast(Comparator.naturalOrder()));
                case "EARLIER_SUBMISSION" -> cmp.thenComparing(Candidate::submittedAt, Comparator.nullsLast(Comparator.naturalOrder()));
                default -> throw new IllegalArgumentException("Unknown tie-break " + t);
            };
        }
        return cmp;
    }

    private static Map<Long, Integer> ranks(List<Candidate> in, Comparator<Candidate> cmp) {
        List<Candidate> sorted = in.stream().sorted(cmp).toList();
        Map<Long, Integer> r = new HashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            int rank = i > 0 && cmp.compare(sorted.get(i - 1), sorted.get(i)) == 0 ? r.get(sorted.get(i - 1).id()) : i + 1;
            r.put(sorted.get(i).id(), rank);
        }
        return r;
    }
}
